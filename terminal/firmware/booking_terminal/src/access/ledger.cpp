// ledger.cpp
//
// Implementation of the durable terminal records (see ledger.h).

#include "ledger.h"

#include <stdio.h>
#include <string.h>

#include "../crypto/b64u.h"
#include "../device/clock_policy.h"

namespace ledger {
namespace {

constexpr int kFormatVersion = 1;
constexpr char kStateName[] = "state";
constexpr char kTempSuffix[] = ".tmp";
constexpr size_t kPublicKeyText = b64u::encodedLength(p256::kPublicKeyLength);
constexpr size_t kSignatureText = b64u::encodedLength(p256::kSignatureLength);

// Fields of an operation log entry: [op, en, act, bid, relatedEn, dkid].
constexpr size_t kOpId = 0, kOpEvent = 1, kOpAct = 2, kOpBid = 3, kOpRelated = 4, kOpDkid = 5;
// Fields of a used ticket entry: [jti, exp].
constexpr size_t kJtiId = 0, kJtiExpiry = 1;

void eventName(int64_t eventNumber, char* out, size_t size) {
  snprintf(out, size, "e%lld", static_cast<long long>(eventNumber));
}

// Event number of a file name "e<n>", or 0 if the name is not one.
int64_t eventNumberOf(const std::string& name) {
  if (name.size() < 2 || name.size() > 20 || name[0] != 'e' || name[1] == '0') return 0;
  int64_t value = 0;
  for (size_t i = 1; i < name.size(); ++i) {
    if (name[i] < '0' || name[i] > '9') return 0;
    value = value * 10 + (name[i] - '0');
  }
  return value;
}

bool endsWith(const std::string& text, const char* suffix) {
  const size_t length = strlen(suffix);
  return text.size() >= length && text.compare(text.size() - length, length, suffix) == 0;
}

bool encodeKey(const uint8_t key[p256::kPublicKeyLength], char text[kPublicKeyText + 1]) {
  return b64u::encode(key, p256::kPublicKeyLength, text, kPublicKeyText + 1);
}

// The state of a terminal without any records.
std::string freshState() {
  JsonDocument state;
  state["v"] = kFormatVersion;
  state["last"] = 0;
  state["loan"] = nullptr;
  state["jtis"].to<JsonArray>();
  state["ops"].to<JsonArray>();
  std::string text;
  serializeJson(state, text);
  return text;
}

// Keeps used ticket IDs until exp + 10 min, but always the newest 64 (section 3.4).
void pruneJtis(JsonArray jtis, int64_t now) {
  size_t count = jtis.size();
  for (size_t i = 0; i < jtis.size() && count > kMinUsedJtis;) {
    if (jtis[i][kJtiExpiry].as<int64_t>() + kJtiKeepSeconds < now) {
      jtis.remove(i);
      --count;
    } else {
      ++i;
    }
  }
}

}  // namespace

bool deviceKeyId(const uint8_t publicKey[p256::kPublicKeyLength],
                 char dkid[kDkidLength + 1]) {
  uint8_t hash[p256::kHashLength];
  return p256::sha256(publicKey, p256::kPublicKeyLength, hash) &&
         b64u::encode(hash, kDkidBytes, dkid, kDkidLength + 1);
}

// ---------------------------------------------------------------------------
// Loading
// ---------------------------------------------------------------------------

bool Ledger::begin(Store* store, const Identity& identity) {
  ready_ = false;
  store_ = store;
  identity_ = identity;
  if (store_ == nullptr) return false;
  std::vector<std::string> names;
  if (!store_->list(&names)) return false;
  bool exists = false;
  for (const std::string& name : names) exists = exists || name == kStateName;
  std::string text;
  if (!exists) {
    text = freshState();
  } else if (!store_->read(kStateName, &text)) {
    return false;
  }
  if (!loadState(text)) return false;
  deleteUncommitted();
  ready_ = true;
  return true;
}

// Parses the state, checks its shape and adopts it. Changes nothing if it is damaged.
bool Ledger::loadState(const std::string& text) {
  JsonDocument parsed;
  if (deserializeJson(parsed, text) != DeserializationError::Ok) return false;
  Loan stored = {};
  if (!parsed["v"].is<int>() || parsed["v"].as<int>() != kFormatVersion ||
      !parsed["last"].is<int64_t>() || parsed["last"].as<int64_t>() < 0 ||
      !parsed["jtis"].is<JsonArray>() || !parsed["ops"].is<JsonArray>()) {
    return false;
  }
  const JsonVariantConst loan = parsed["loan"];
  if (!loan.isNull()) {
    const char* dkid = loan["dkid"] | "";
    const char* op = loan["op"] | "";
    if (!loan["bid"].is<int64_t>() || !loan["start"].is<int64_t>() || !loan["end"].is<int64_t>() ||
        strlen(dkid) != kDkidLength || strlen(op) != kIdLength || !loan["dpk"].is<const char*>() ||
        !b64u::decodeExact(loan["dpk"].as<const char*>(), stored.devicePublicKey,
                           sizeof(stored.devicePublicKey))) {
      return false;
    }
    stored.active = true;
    stored.bookingId = loan["bid"].as<int64_t>();
    stored.start = loan["start"].as<int64_t>();
    stored.end = loan["end"].as<int64_t>();
    strcpy(stored.dkid, dkid);
    strcpy(stored.op, op);
  }
  loan_ = stored;
  lastEvent_ = parsed["last"].as<int64_t>();
  state_ = parsed;
  return true;
}

// Files of events after "last" were written by a commit that did not finish.
void Ledger::deleteUncommitted() {
  std::vector<std::string> names;
  if (!store_->list(&names)) return;
  for (const std::string& name : names) {
    if (endsWith(name, kTempSuffix) || eventNumberOf(name) > lastEvent_) {
      store_->remove(name.c_str());
    }
  }
}

// ---------------------------------------------------------------------------
// State
// ---------------------------------------------------------------------------

int64_t Ledger::unacknowledged(int64_t ack) const {
  if (ack < 0) ack = 0;
  return ack >= lastEvent_ ? 0 : lastEvent_ - ack;
}

bool Ledger::overdue(const Conditions& conditions) const {
  return loan_.active && conditions.clockTrusted &&
         conditions.now > loan_.end + kOverdueGraceSeconds;
}

bool Ledger::findOperation(const char* op, Operation* operation) const {
  if (op == nullptr) return false;
  for (JsonArrayConst entry : state_["ops"].as<JsonArrayConst>()) {
    if (strcmp(entry[kOpId] | "", op) != 0) continue;
    if (operation != nullptr) {
      const char* act = entry[kOpAct] | "";
      operation->act = act[0];
      operation->eventNumber = entry[kOpEvent].as<int64_t>();
      operation->bookingId = entry[kOpBid].as<int64_t>();
      operation->relatedEventNumber = entry[kOpRelated].as<int64_t>();
      strncpy(operation->dkid, entry[kOpDkid] | "", kDkidLength);
      operation->dkid[kDkidLength] = '\0';
    }
    return true;
  }
  return false;
}

// ---------------------------------------------------------------------------
// Before the CHALLENGE
// ---------------------------------------------------------------------------

const char* Ledger::preflightCheckIn(const CheckIn& checkIn) const {
  if (!ready_) return "STORAGE_ERROR";
  Operation operation;
  bool known = false;
  return checkOperation(checkIn, &operation, &known);
}

// The conditions of a new CHECK_IN, checked after a valid PROOF and after the idempotency
// lookup, in the order of section 10.3: ticket time and trusted clock, queue capacity, then
// the other local conditions.
const char* Ledger::checkConditionsCheckIn(const CheckIn& checkIn,
                                            const Conditions& conditions) const {
  if (const char* error = clock_policy::checkTicketTime(
          conditions.clockTrusted, conditions.now, checkIn.ticketNotBefore,
          checkIn.ticketExpiry)) {
    return error;
  }
  // Capacity first, so that a full queue always answers STORAGE_FULL and the phone can SYNC.
  if (unacknowledged(conditions.ack) >= kCheckInLimit) return "STORAGE_FULL";
  for (JsonArrayConst entry : state_["jtis"].as<JsonArrayConst>()) {
    if (strcmp(entry[kJtiId] | "", checkIn.jti) == 0) return "TICKET_USED";
  }
  if (loan_.active && loan_.bookingId == checkIn.bookingId) return "ALREADY_STARTED";
  for (JsonArrayConst entry : state_["ops"].as<JsonArrayConst>()) {
    if (strcmp(entry[kOpAct] | "", "I") == 0 &&
        entry[kOpBid].as<int64_t>() == checkIn.bookingId) {
      return "ALREADY_STARTED";
    }
  }
  if (loan_.active) {
    if (!overdue(conditions)) return "RESOURCE_IN_USE";
    if (!conditions.doorClosed) return "DOOR_OPEN";
  }
  return nullptr;
}

// A known op must describe the same CHECK_IN: act, bid and device key (section 10.3).
const char* Ledger::checkOperation(const CheckIn& checkIn, Operation* operation,
                                   bool* known) const {
  *known = findOperation(checkIn.op, operation);
  if (!*known) return nullptr;
  char dkid[kDkidLength + 1];
  if (!deviceKeyId(checkIn.devicePublicKey, dkid)) return "STORAGE_ERROR";
  if (operation->act != 'I' || operation->bookingId != checkIn.bookingId ||
      strcmp(operation->dkid, dkid) != 0) {
    return "OP_CONFLICT";
  }
  return nullptr;
}

const char* Ledger::preflightCheckOut(CheckOut* checkOut) {
  if (!ready_ || checkOut == nullptr) return "STORAGE_ERROR";
  Operation operation;
  if (findOperation(checkOut->op, &operation)) {
    // A retry: compare act and bid (section 9.3), then the key saved with the operation.
    if (operation.act != 'O' || operation.bookingId != checkOut->bookingId) return "OP_CONFLICT";
    return readSavedKey(operation, checkOut->devicePublicKey) ? nullptr : "STORAGE_ERROR";
  }
  if (!loan_.active || loan_.bookingId != checkOut->bookingId) return "NO_ACTIVE_LOAN";
  memcpy(checkOut->devicePublicKey, loan_.devicePublicKey, sizeof(checkOut->devicePublicKey));
  return nullptr;
}

const char* Ledger::preflightQuery(Query* query) {
  if (!ready_ || query == nullptr || query->op == nullptr) return "STORAGE_ERROR";
  Operation operation;
  if (!findOperation(query->op, &operation)) return "NOT_FOUND";
  if (!readSavedKey(operation, query->devicePublicKey)) return "STORAGE_ERROR";
  query->bookingId = operation.bookingId;
  return nullptr;
}

// ---------------------------------------------------------------------------
// After a valid PROOF
// ---------------------------------------------------------------------------

const char* Ledger::commitCheckIn(const CheckIn& checkIn, const Conditions& conditions,
                                  JsonDocument* result, bool* created) {
  *created = false;
  if (!ready_ || result == nullptr) return "STORAGE_ERROR";
  char dkid[kDkidLength + 1];
  char dpkText[kPublicKeyText + 1];
  if (checkIn.op == nullptr || checkIn.jti == nullptr || strlen(checkIn.op) != kIdLength ||
      !deviceKeyId(checkIn.devicePublicKey, dkid) || !encodeKey(checkIn.devicePublicKey, dpkText)) {
    return "STORAGE_ERROR";
  }

  // 1. A known op returns the saved receipt (or is a conflict).
  Operation operation;
  bool known = false;
  if (const char* conflict = checkOperation(checkIn, &operation, &known)) return conflict;
  if (known) return savedResult(operation, result) ? nullptr : "STORAGE_ERROR";
  // 2. Ticket time, capacity and the mutable conditions, only after a valid device PROOF.
  if (const char* error = checkConditionsCheckIn(checkIn, conditions)) return error;

  // 3. Receipts: AUTO_END for an overdue loan first, then the CHECK_IN.
  int64_t eventNumber = lastEvent_;
  int64_t related = 0;
  JsonDocument autoEnd;
  if (loan_.active) {
    related = ++eventNumber;
    char oldKey[kPublicKeyText + 1];
    if (!encodeKey(loan_.devicePublicKey, oldKey) ||
        !buildReceipt(related, "-", "AUTO_END", loan_.bookingId, loan_.dkid, "-", conditions.now,
                      conditions.clockTrusted, autoEnd["r"].to<JsonObject>())) {
      return "STORAGE_ERROR";
    }
    autoEnd["dpk"] = oldKey;
  }
  ++eventNumber;
  JsonDocument event;
  if (!buildReceipt(eventNumber, checkIn.op, "CHECK_IN", checkIn.bookingId, dkid, checkIn.jti,
                    conditions.now, conditions.clockTrusted, event["r"].to<JsonObject>())) {
    return "STORAGE_ERROR";
  }
  event["dpk"] = dpkText;

  JsonDocument next = state_;
  next["last"] = eventNumber;
  JsonObject loan = next["loan"].to<JsonObject>();
  loan["bid"] = checkIn.bookingId;
  loan["dkid"] = dkid;
  loan["dpk"] = dpkText;
  loan["op"] = checkIn.op;
  loan["start"] = conditions.now;
  loan["end"] = checkIn.bookingEnd;
  JsonArray jti = next["jtis"].as<JsonArray>().add<JsonArray>();
  jti.add(checkIn.jti);
  jti.add(checkIn.ticketExpiry);
  pruneJtis(next["jtis"].as<JsonArray>(), conditions.now);
  JsonArray op = next["ops"].as<JsonArray>().add<JsonArray>();
  op.add(checkIn.op);
  op.add(eventNumber);
  op.add("I");
  op.add(checkIn.bookingId);
  op.add(related);
  op.add(dkid);

  // 4. One atomic write: the event files, then the state as the commit point.
  char name[24];
  std::string text;
  if (related != 0) {
    eventName(related, name, sizeof(name));
    serializeJson(autoEnd, text);
    if (!store_->writeAtomic(name, text)) return "STORAGE_ERROR";
  }
  eventName(eventNumber, name, sizeof(name));
  text.clear();
  serializeJson(event, text);
  if (!store_->writeAtomic(name, text)) return "STORAGE_ERROR";
  text.clear();
  serializeJson(next, text);
  if (!store_->writeAtomic(kStateName, text)) return "STORAGE_ERROR";

  // 5. Committed: adopt the new state.
  loadState(text);
  result->clear();
  (*result)["receipt"] = event["r"];
  if (related != 0) (*result)["related"].add(autoEnd["r"]);
  *created = true;
  return nullptr;
}

const char* Ledger::commitCheckOut(const CheckOut& checkOut, const Conditions& conditions,
                                   JsonDocument* result, bool* created) {
  if (created == nullptr || result == nullptr || !ready_ || checkOut.op == nullptr) {
    return "STORAGE_ERROR";
  }
  *created = false;
  char dkid[kDkidLength + 1];
  char dpkText[kPublicKeyText + 1];
  if (!deviceKeyId(checkOut.devicePublicKey, dkid) ||
      !encodeKey(checkOut.devicePublicKey, dpkText)) return "STORAGE_ERROR";

  Operation operation;
  if (findOperation(checkOut.op, &operation)) {
    if (operation.act != 'O' || operation.bookingId != checkOut.bookingId ||
        strcmp(operation.dkid, dkid) != 0) return "OP_CONFLICT";
    return savedResult(operation, result) ? nullptr : "STORAGE_ERROR";
  }
  if (!loan_.active || loan_.bookingId != checkOut.bookingId ||
      strcmp(loan_.dkid, dkid) != 0 ||
      memcmp(loan_.devicePublicKey, checkOut.devicePublicKey,
             sizeof(loan_.devicePublicKey)) != 0) return "NO_ACTIVE_LOAN";
  if (unacknowledged(conditions.ack) >= kQueueCapacity) return "STORAGE_FULL";
  if (!conditions.doorClosed) return "DOOR_OPEN";

  const int64_t eventNumber = lastEvent_ + 1;
  JsonDocument event;
  if (!buildReceipt(eventNumber, checkOut.op, "CHECK_OUT", checkOut.bookingId, dkid, "-",
                    conditions.now, conditions.clockTrusted, event["r"].to<JsonObject>())) {
    return "STORAGE_ERROR";
  }
  event["dpk"] = dpkText;
  JsonDocument next = state_;
  next["last"] = eventNumber;
  next["loan"] = nullptr;
  JsonArray op = next["ops"].as<JsonArray>().add<JsonArray>();
  op.add(checkOut.op);
  op.add(eventNumber);
  op.add("O");
  op.add(checkOut.bookingId);
  op.add(0);
  op.add(dkid);

  // One atomic write: the event file, then the state as the commit point.
  char name[24];
  eventName(eventNumber, name, sizeof(name));
  std::string text;
  serializeJson(event, text);
  if (!store_->writeAtomic(name, text)) return "STORAGE_ERROR";
  text.clear();
  serializeJson(next, text);
  if (!store_->writeAtomic(kStateName, text)) return "STORAGE_ERROR";
  loadState(text);
  result->clear();
  (*result)["receipt"] = event["r"];
  *created = true;
  return nullptr;
}

const char* Ledger::commitAutoEnd(const Conditions& conditions, bool* created) {
  if (created == nullptr) return "STORAGE_ERROR";
  *created = false;
  if (!ready_) return "STORAGE_ERROR";
  if (!overdue(conditions)) return nullptr;
  if (unacknowledged(conditions.ack) >= kQueueCapacity) return "STORAGE_FULL";
  if (!conditions.doorClosed) return "DOOR_OPEN";

  const int64_t eventNumber = lastEvent_ + 1;
  JsonDocument event;
  char dpkText[kPublicKeyText + 1];
  if (!encodeKey(loan_.devicePublicKey, dpkText) ||
      !buildReceipt(eventNumber, "-", "AUTO_END", loan_.bookingId, loan_.dkid, "-",
                    conditions.now, conditions.clockTrusted, event["r"].to<JsonObject>())) {
    return "STORAGE_ERROR";
  }
  event["dpk"] = dpkText;
  // No operation log entry: an AUTO_END has no op. Its receipt waits in the queue for SYNC.
  JsonDocument next = state_;
  next["last"] = eventNumber;
  next["loan"] = nullptr;

  // One atomic write: the event file, then the state as the commit point. After a power
  // loss in between, begin() deletes the event file and the loan is still active, so the
  // next check writes the same AUTO_END again: never twice.
  char name[24];
  eventName(eventNumber, name, sizeof(name));
  std::string text;
  serializeJson(event, text);
  if (!store_->writeAtomic(name, text)) return "STORAGE_ERROR";
  text.clear();
  serializeJson(next, text);
  if (!store_->writeAtomic(kStateName, text)) return "STORAGE_ERROR";
  loadState(text);
  *created = true;
  return nullptr;
}

bool Ledger::queryResult(const char* op, JsonDocument* result) {
  Operation operation;
  return ready_ && result != nullptr && findOperation(op, &operation) &&
         savedResult(operation, result);
}

// Signs a receipt (sections 4 and 9.6) and fills its JSON fields.
bool Ledger::buildReceipt(int64_t eventNumber, const char* op, const char* act, int64_t bookingId,
                          const char* dkid, const char* jti, int64_t time, bool trusted,
                          JsonObject receipt) {
  // Not const: ArduinoJson keeps a const char array by reference, a char array is copied.
  char tq[2] = {clock_policy::timeQuality(trusted), '\0'};
  // RCPT = BLEBK1|RCPT|<tid>|<rid>|<en>|<op or ->|<act>|<bid>|<dkid>|<jti or ->|<ts>|<tq>
  char rcpt[256];
  const int length =
      snprintf(rcpt, sizeof(rcpt), "BLEBK1|RCPT|%lld|%lld|%lld|%s|%s|%lld|%s|%s|%lld|%s",
               static_cast<long long>(identity_.terminalId),
               static_cast<long long>(identity_.resourceId), static_cast<long long>(eventNumber),
               op, act, static_cast<long long>(bookingId), dkid, jti,
               static_cast<long long>(time), tq);
  if (length <= 0 || static_cast<size_t>(length) >= sizeof(rcpt)) return false;
  uint8_t signature[p256::kSignatureLength];
  char signatureText[kSignatureText + 1];
  if (!p256::sign(identity_.privateKey, reinterpret_cast<const uint8_t*>(rcpt),
                            static_cast<size_t>(length), identity_.random, signature) ||
      !b64u::encode(signature, sizeof(signature), signatureText, sizeof(signatureText))) {
    return false;
  }
  receipt["v"] = 1;
  receipt["tid"] = identity_.terminalId;
  receipt["rid"] = identity_.resourceId;
  receipt["en"] = eventNumber;
  receipt["op"] = op;
  receipt["act"] = act;
  receipt["bid"] = bookingId;
  receipt["dkid"] = dkid;
  receipt["jti"] = jti;
  receipt["ts"] = time;
  receipt["tq"] = tq;
  receipt["sig"] = signatureText;
  return true;
}

// ---------------------------------------------------------------------------
// Saved events
// ---------------------------------------------------------------------------

bool Ledger::readEvent(int64_t eventNumber, JsonDocument* event) {
  char name[24];
  eventName(eventNumber, name, sizeof(name));
  std::string text;
  return store_->read(name, &text) && deserializeJson(*event, text) == DeserializationError::Ok &&
         (*event)["r"].is<JsonObject>();
}

bool Ledger::savedResult(const Operation& operation, JsonDocument* result) {
  JsonDocument event;
  if (!readEvent(operation.eventNumber, &event)) return false;
  JsonDocument related;
  if (operation.relatedEventNumber != 0 && !readEvent(operation.relatedEventNumber, &related)) {
    return false;
  }
  result->clear();
  (*result)["receipt"] = event["r"];
  if (operation.relatedEventNumber != 0) (*result)["related"].add(related["r"]);
  return true;
}

// The device key saved with the event of an operation.
bool Ledger::readSavedKey(const Operation& operation, uint8_t publicKey[p256::kPublicKeyLength]) {
  JsonDocument event;
  return readEvent(operation.eventNumber, &event) && event["dpk"].is<const char*>() &&
         b64u::decodeExact(event["dpk"].as<const char*>(), publicKey, p256::kPublicKeyLength);
}

// ---------------------------------------------------------------------------
// Upload, pruning, reset
// ---------------------------------------------------------------------------

bool Ledger::pendingReceipts(int64_t ack, JsonDocument* reply) {
  if (!ready_ || reply == nullptr || ack < 0 || ack > lastEvent_) return false;
  reply->clear();
  (*reply)["t"] = "SYNC_RESULT";
  JsonArray receipts = (*reply)["receipts"].to<JsonArray>();
  for (int64_t en = ack + 1; en <= lastEvent_ && receipts.size() < kMaxSyncReceipts; ++en) {
    JsonDocument event;
    if (!readEvent(en, &event)) return false;
    receipts.add(event["r"]);
    if (measureJson(*reply) > kMaxMessageLength) {
      // The last receipt does not fit any more; it goes out with the next SYNC.
      receipts.remove(receipts.size() - 1);
      if (receipts.size() == 0) return false;
      break;
    }
  }
  return true;
}

bool Ledger::prune(int64_t ack, int64_t now) {
  if (!ready_) return false;
  JsonDocument next = state_;
  JsonArray ops = next["ops"].as<JsonArray>();
  // Keep all unacknowledged operations and the newest 200.
  for (size_t i = 0; i < ops.size();) {
    const bool newest = ops.size() - i <= kOpLogKeep;
    if (ops[i][kOpEvent].as<int64_t>() > ack || newest) {
      ++i;
    } else {
      ops.remove(i);
    }
  }
  pruneJtis(next["jtis"].as<JsonArray>(), now);
  std::string text;
  serializeJson(next, text);
  if (!store_->writeAtomic(kStateName, text)) return false;
  loadState(text);

  // Committed: delete event files that nothing refers to any more.
  std::vector<std::string> names;
  if (!store_->list(&names)) return true;
  for (const std::string& name : names) {
    const int64_t number = eventNumberOf(name);
    if (number == 0 || number > ack) continue;
    bool needed = false;
    for (JsonArrayConst entry : state_["ops"].as<JsonArrayConst>()) {
      needed = needed || entry[kOpEvent].as<int64_t>() == number ||
               entry[kOpRelated].as<int64_t>() == number;
    }
    if (!needed) store_->remove(name.c_str());
  }
  return true;
}

bool Ledger::erase() {
  if (store_ == nullptr) return false;
  std::vector<std::string> names;
  if (!store_->list(&names)) return false;
  bool ok = true;
  for (const std::string& name : names) ok = store_->remove(name.c_str()) && ok;
  ready_ = ok && loadState(freshState());
  return ok;
}

}  // namespace ledger
