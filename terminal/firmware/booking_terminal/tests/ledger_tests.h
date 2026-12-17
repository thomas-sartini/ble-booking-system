// ledger_tests.h
//
// Tests for the durable terminal records (ledger), included by host_tests.cpp after
// crypto_tests.h. They run the ledger on an in-memory store that can fail writes, to check
// the CHECK_IN receipt against tools/ble-ref/ble-test-vectors.json and that an interrupted commit
// never leaves a mix of old and new state.

#pragma once

#include <map>
#include <string>

#include "../src/access/ledger.h"

namespace ledger_harness {

// A flat in-memory folder. writeAtomic() fails (and changes nothing) once `writesLeft`
// reaches 0; a negative value never fails.
class MemoryStore : public ledger::Store {
 public:
  bool read(const char* name, std::string* data) override {
    auto it = files.find(name);
    if (it == files.end()) return false;
    *data = it->second;
    return true;
  }
  bool writeAtomic(const char* name, const std::string& data) override {
    if (writesLeft == 0) return false;
    if (writesLeft > 0) --writesLeft;
    files[name] = data;
    return true;
  }
  bool remove(const char* name) override {
    files.erase(name);
    return true;
  }
  bool list(std::vector<std::string>* names) override {
    names->clear();
    for (const auto& file : files) names->push_back(file.first);
    return true;
  }
  bool has(const char* name) const { return files.count(name) != 0; }

  std::map<std::string, std::string> files;
  int writesLeft = -1;
};

static ledger::Identity identity() {
  ledger::Identity id = {};
  id.terminalId = kVectorTid;
  id.resourceId = kVectorRid;
  const Bytes key = fromHex(keyVector("terminal").privateHex);
  memcpy(id.privateKey, key.data(), sizeof(id.privateKey));
  id.random = testRandom;
  return id;
}

static const char* const kOp1 = "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f";
static const char* const kOp2 = "11111111-2222-4333-8444-555555555555";
static const char* const kOp3 = "66666666-7777-4888-9999-aaaaaaaaaaaa";
static const char* const kJti2 = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
static const char* const kJti3 = "bbbbbbbb-cccc-4ddd-8eee-ffffffffffff";

// The CHECK_IN of the vector scenario.
static ledger::CheckIn vectorCheckIn() {
  ledger::CheckIn c = {};
  c.op = kOp1;
  c.jti = kTicketJti;
  c.bookingId = kBookingId;
  c.bookingEnd = kBookingEnd;
  c.ticketNotBefore = kTicketNbf;
  c.ticketExpiry = kTicketExp;
  const Bytes dpk = fromHex(keyVector("device").hex);
  memcpy(c.devicePublicKey, dpk.data(), sizeof(c.devicePublicKey));
  return c;
}

static ledger::Conditions at(int64_t now, bool doorClosed = true, int64_t ack = 0,
                             bool trusted = true) {
  return ledger::Conditions{now, trusted, doorClosed, ack};
}

static std::string text(JsonVariantConst value) {
  std::string out;
  serializeJson(value, out);
  return out;
}

// Rebuilds the RCPT string of a receipt and checks its signature with the terminal key.
static bool receiptSignatureValid(JsonVariantConst r) {
  char rcpt[256];
  snprintf(rcpt, sizeof(rcpt), "BLEBK1|RCPT|%lld|%lld|%lld|%s|%s|%lld|%s|%s|%lld|%s",
           static_cast<long long>(r["tid"].as<int64_t>()),
           static_cast<long long>(r["rid"].as<int64_t>()),
           static_cast<long long>(r["en"].as<int64_t>()), r["op"].as<const char*>(),
           r["act"].as<const char*>(), static_cast<long long>(r["bid"].as<int64_t>()),
           r["dkid"].as<const char*>(), r["jti"].as<const char*>(),
           static_cast<long long>(r["ts"].as<int64_t>()), r["tq"].as<const char*>());
  const Bytes signature = decodeB64u(r["sig"] | "");
  const Bytes key = fromHex(keyVector("terminal").hex);
  return signature.size() == p256::kSignatureLength &&
         p256::verify(key.data(), reinterpret_cast<const uint8_t*>(rcpt), strlen(rcpt),
                                signature.data());
}

// A store holding the committed vector CHECK_IN.
static MemoryStore checkedInStore() {
  MemoryStore store;
  ledger::Ledger l;
  l.begin(&store, identity());
  JsonDocument result;
  bool created = false;
  l.commitCheckIn(vectorCheckIn(), at(kCheckInTime), &result, &created);
  return store;
}

}  // namespace ledger_harness

static void testLedgerVectorReceipt() {
  using namespace ledger_harness;
  char dkid[ledger::kDkidLength + 1];
  CHECK(ledger::deviceKeyId(vectorCheckIn().devicePublicKey, dkid));
  CHECK(strcmp(dkid, "6eKELOPC1xF8xKNJWprDIQ") == 0);

  MemoryStore store;
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()) && l.ready());
  CHECK(!l.loan().active && l.lastEvent() == 0);
  CHECK(l.preflightCheckIn(vectorCheckIn()) == nullptr);
  JsonDocument result;
  bool created = false;
  CHECK(l.commitCheckIn(vectorCheckIn(), at(kCheckInTime), &result, &created) == nullptr);
  CHECK(created);
  // Deterministic signature (RFC 6979): the receipt is byte-exact.
  CHECK(text(result["receipt"]) == kReceiptJson);
  CHECK(result["related"].isNull());
  CHECK(l.lastEvent() == 1 && l.loan().active && l.loan().bookingId == kBookingId);
  CHECK(l.loan().start == kCheckInTime && l.loan().end == kBookingEnd);
  CHECK(strcmp(l.loan().op, kOp1) == 0 && strcmp(l.loan().dkid, dkid) == 0);
  CHECK(store.has("state") && store.has("e1"));

  // Same op again: the saved receipt, no new event.
  JsonDocument again;
  CHECK(l.commitCheckIn(vectorCheckIn(), at(kCheckInTime + 50), &again, &created) == nullptr);
  CHECK(!created && text(again["receipt"]) == kReceiptJson && l.lastEvent() == 1);
  // Same op, different content: OP_CONFLICT.
  ledger::CheckIn other = vectorCheckIn();
  other.bookingId = kBookingId + 1;
  CHECK(strcmp(l.commitCheckIn(other, at(kCheckInTime), &again, &created), "OP_CONFLICT") == 0);
  other = vectorCheckIn();
  other.devicePublicKey[64] ^= 1;
  CHECK(strcmp(l.commitCheckIn(other, at(kCheckInTime), &again, &created), "OP_CONFLICT") == 0);
  CHECK(!created && l.lastEvent() == 1);

  // After a restart everything is still there.
  ledger::Ledger reloaded;
  CHECK(reloaded.begin(&store, identity()));
  CHECK(reloaded.lastEvent() == 1 && reloaded.loan().active);
  CHECK(memcmp(&reloaded.loan(), &l.loan(), sizeof(ledger::Loan)) == 0);
  ledger::Operation operation = {};
  CHECK(reloaded.findOperation(kOp1, &operation));
  CHECK(operation.act == 'I' && operation.eventNumber == 1 && operation.bookingId == kBookingId &&
        operation.relatedEventNumber == 0);
  CHECK(reloaded.savedResult(operation, &again) && text(again["receipt"]) == kReceiptJson);
  CHECK(!reloaded.findOperation(kOp2, &operation));
}

static void testLedgerPreflight() {
  using namespace ledger_harness;
  MemoryStore store = checkedInStore();
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));
  const int64_t overdueAt = kBookingEnd + ledger::kOverdueGraceSeconds + 1;

  ledger::CheckIn next = vectorCheckIn();
  next.op = kOp2;
  next.ticketExpiry = overdueAt + 600;  // A ticket still valid at every time used below.
  // The known op: a retry, compared only (section 9.3), even with the ticket used.
  CHECK(l.preflightCheckIn(vectorCheckIn()) == nullptr);
  ledger::CheckIn conflict = vectorCheckIn();
  conflict.bookingId = kBookingId + 1;
  CHECK(strcmp(l.preflightCheckIn(conflict), "OP_CONFLICT") == 0);
  conflict = vectorCheckIn();
  conflict.devicePublicKey[64] ^= 1;
  CHECK(strcmp(l.preflightCheckIn(conflict), "OP_CONFLICT") == 0);
  // Mutable checks are deferred until after the device proof.
  CHECK(l.preflightCheckIn(next) == nullptr);
  JsonDocument result;
  bool created = false;
  CHECK(strcmp(l.commitCheckIn(next, at(overdueAt), &result, &created), "TICKET_USED") == 0);
  next.jti = kJti2;
  CHECK(l.preflightCheckIn(next) == nullptr);
  CHECK(strcmp(l.commitCheckIn(next, at(kCheckInTime + 60), &result, &created),
               "ALREADY_STARTED") == 0);
  next.bookingId = kBookingId + 1;
  CHECK(l.preflightCheckIn(next) == nullptr);
  CHECK(strcmp(l.commitCheckIn(next, at(kCheckInTime + 60), &result, &created),
               "RESOURCE_IN_USE") == 0);
  // Not yet overdue (exactly bend + 15 min).
  CHECK(strcmp(l.commitCheckIn(next, at(overdueAt - 1), &result, &created),
               "RESOURCE_IN_USE") == 0);
  // With an UNTRUSTED clock a loan is never overdue (section 10.4), and a new CHECK_IN is
  // refused before that anyway (section 10.3, step 2).
  CHECK(strcmp(l.commitCheckIn(next, at(overdueAt, true, 0, false), &result, &created),
               "TIME_UNTRUSTED") == 0);
  CHECK(!l.overdue(at(overdueAt - 1)) && l.overdue(at(overdueAt)));
  CHECK(!l.overdue(at(overdueAt, true, 0, false)));
  // Overdue, but the door is open.
  CHECK(strcmp(l.commitCheckIn(next, at(overdueAt, false), &result, &created),
               "DOOR_OPEN") == 0);
  CHECK(l.preflightCheckIn(next) == nullptr);

  // Read-only: nothing written.
  CHECK(store.files.size() == 2 && l.lastEvent() == 1);
}

// CHECK_OUT before the challenge (section 9.3): loan of bid, key of the loan; clock and door
// do not matter here.
static void testLedgerPreflightCheckOut() {
  using namespace ledger_harness;
  MemoryStore empty;
  ledger::Ledger none;
  CHECK(none.begin(&empty, identity()));
  ledger::CheckOut checkOut = {kCheckOutOp, kBookingId, {}};
  CHECK(strcmp(none.preflightCheckOut(&checkOut), "NO_ACTIVE_LOAN") == 0);

  MemoryStore store = checkedInStore();
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));
  CHECK(l.preflightCheckOut(&checkOut) == nullptr);
  CHECK(Bytes(checkOut.devicePublicKey, checkOut.devicePublicKey + p256::kPublicKeyLength) ==
        fromHex(keyVector("device").hex));
  checkOut.bookingId = kBookingId + 1;
  CHECK(strcmp(l.preflightCheckOut(&checkOut), "NO_ACTIVE_LOAN") == 0);
  // The op of the CHECK_IN: known, but another act.
  checkOut = {kOp1, kBookingId, {}};
  CHECK(strcmp(l.preflightCheckOut(&checkOut), "OP_CONFLICT") == 0);
  CHECK(l.preflightCheckOut(nullptr) != nullptr);
  CHECK(store.files.size() == 2 && l.lastEvent() == 1);
}

static void testLedgerCheckOutCommitAndRetry() {
  using namespace ledger_harness;
  MemoryStore store = checkedInStore();
  ledger::Ledger ledger;
  CHECK(ledger.begin(&store, identity()));
  ledger::CheckOut request = {kCheckOutOp, kBookingId, {}};
  CHECK(ledger.preflightCheckOut(&request) == nullptr);
  JsonDocument result;
  bool created = false;
  CHECK(strcmp(ledger.commitCheckOut(request, at(kCheckOutTime, false), &result, &created),
               "DOOR_OPEN") == 0);
  CHECK(!created && ledger.loan().active && ledger.lastEvent() == 1);
  CHECK(ledger.commitCheckOut(request, at(kCheckOutTime), &result, &created) == nullptr);
  CHECK(created && !ledger.loan().active && ledger.lastEvent() == 2);
  CHECK(text(result["receipt"]) == kCheckOutReceiptJson);
  CHECK(receiptSignatureValid(result["receipt"]));
  CHECK(store.has("e2"));

  JsonDocument repeated;
  CHECK(ledger.commitCheckOut(request, at(kCheckOutTime + 30), &repeated, &created) == nullptr);
  CHECK(!created && ledger.lastEvent() == 2);
  CHECK(text(repeated["receipt"]) == kCheckOutReceiptJson);
  ledger::Ledger restarted;
  CHECK(restarted.begin(&store, identity()) && !restarted.loan().active);
  CHECK(restarted.preflightCheckOut(&request) == nullptr);
  CHECK(restarted.commitCheckOut(request, at(kCheckOutTime + 60), &repeated, &created) == nullptr);
  CHECK(!created && restarted.lastEvent() == 2);
}

// QUERY (section 9.3): an unknown op is NOT_FOUND; a known op gives its saved booking, the
// device key saved with it and its saved receipt, at any capacity and without a new event.
static void testLedgerQuery() {
  using namespace ledger_harness;
  MemoryStore store = checkedInStore();
  ledger::Ledger ledger;
  CHECK(ledger.begin(&store, identity()));
  ledger::Query unknown = {kOp2, 0, {}};
  CHECK(strcmp(ledger.preflightQuery(&unknown), "NOT_FOUND") == 0);
  CHECK(ledger.preflightQuery(nullptr) != nullptr);

  ledger::Query query = {kOp1, 0, {}};
  CHECK(ledger.preflightQuery(&query) == nullptr);
  CHECK(query.bookingId == kBookingId);
  CHECK(Bytes(query.devicePublicKey, query.devicePublicKey + p256::kPublicKeyLength) ==
        fromHex(keyVector("device").hex));
  JsonDocument result;
  CHECK(ledger.queryResult(kOp1, &result) && text(result["receipt"]) == kReceiptJson);
  CHECK(!ledger.queryResult(kOp2, &result));
  CHECK(ledger.lastEvent() == 1);
}

static void testLedgerAutoEnd() {
  using namespace ledger_harness;
  MemoryStore store = checkedInStore();
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));
  const int64_t now = kBookingEnd + ledger::kOverdueGraceSeconds + 300;

  ledger::CheckIn next = vectorCheckIn();
  next.op = kOp2;
  next.jti = kJti2;
  next.bookingId = kBookingId + 1;
  next.bookingEnd = now + 3600;
  next.ticketExpiry = now + 600;
  next.devicePublicKey[64] ^= 1;  // Another device; the key need not be valid here.
  JsonDocument result;
  bool created = false;
  CHECK(l.commitCheckIn(next, at(now), &result, &created) == nullptr);
  CHECK(created && l.lastEvent() == 3);

  JsonObjectConst autoEnd = result["related"][0];
  CHECK(result["related"].size() == 1);
  CHECK(autoEnd["en"] == 2 && strcmp(autoEnd["act"] | "", "AUTO_END") == 0);
  CHECK(autoEnd["bid"] == kBookingId && strcmp(autoEnd["dkid"] | "", "6eKELOPC1xF8xKNJWprDIQ") == 0);
  CHECK(strcmp(autoEnd["op"] | "", "-") == 0 && strcmp(autoEnd["jti"] | "", "-") == 0);
  CHECK(autoEnd["ts"] == now && strcmp(autoEnd["tq"] | "", "T") == 0);
  CHECK(receiptSignatureValid(autoEnd));

  JsonObjectConst receipt = result["receipt"];
  CHECK(receipt["en"] == 3 && strcmp(receipt["act"] | "", "CHECK_IN") == 0);
  CHECK(receipt["bid"] == kBookingId + 1 && strcmp(receipt["op"] | "", kOp2) == 0);
  CHECK(strcmp(receipt["jti"] | "", kJti2) == 0 && receiptSignatureValid(receipt));
  CHECK(l.loan().bookingId == kBookingId + 1 && l.loan().start == now);
  CHECK(store.has("e2") && store.has("e3"));

  // A retry returns both receipts again.
  JsonDocument again;
  CHECK(l.commitCheckIn(next, at(now + 5), &again, &created) == nullptr);
  CHECK(!created && text(again) == text(result));
  ledger::Operation operation = {};
  CHECK(l.findOperation(kOp2, &operation) && operation.relatedEventNumber == 2);
  // The first booking cannot be checked in again (bid already used here).
  ledger::CheckIn first = vectorCheckIn();
  first.op = kOp3;
  first.jti = kJti3;
  first.ticketExpiry = now + 600;
  CHECK(l.preflightCheckIn(first) == nullptr);
  CHECK(strcmp(l.commitCheckIn(first, at(now), &again, &created), "ALREADY_STARTED") == 0);
}

// T-120: an overdue loan ends on its own with an AUTO_END once the door is closed.
static void testLedgerAutoEndWithoutCheckIn() {
  using namespace ledger_harness;
  MemoryStore store = checkedInStore();
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));
  const int64_t overdueAt = kBookingEnd + ledger::kOverdueGraceSeconds + 1;
  const std::string stateBefore = store.files["state"];
  bool created = true;

  // Nothing to do: not yet overdue, or an UNTRUSTED clock (section 10.4).
  CHECK(l.commitAutoEnd(at(overdueAt - 1), &created) == nullptr && !created);
  CHECK(l.commitAutoEnd(at(overdueAt, true, 0, false), &created) == nullptr && !created);
  // Overdue, but the door is open: the loan stays active, nothing is written.
  CHECK(strcmp(l.commitAutoEnd(at(overdueAt, false), &created), "DOOR_OPEN") == 0 && !created);
  CHECK(l.loan().active && l.lastEvent() == 1 && store.files["state"] == stateBefore);
  CHECK(store.files.size() == 2);

  // Door closed: one AUTO_END for the loan, signed, and the loan is gone.
  CHECK(l.commitAutoEnd(at(overdueAt + 60), &created) == nullptr && created);
  CHECK(!l.loan().active && l.lastEvent() == 2 && store.has("e2"));
  JsonDocument reply;
  CHECK(l.pendingReceipts(1, &reply) && reply["receipts"].size() == 1);
  JsonObjectConst autoEnd = reply["receipts"][0];
  CHECK(autoEnd["en"] == 2 && strcmp(autoEnd["act"] | "", "AUTO_END") == 0);
  CHECK(autoEnd["bid"] == kBookingId && strcmp(autoEnd["dkid"] | "", "6eKELOPC1xF8xKNJWprDIQ") == 0);
  CHECK(strcmp(autoEnd["op"] | "", "-") == 0 && strcmp(autoEnd["jti"] | "", "-") == 0);
  CHECK(autoEnd["ts"] == overdueAt + 60 && strcmp(autoEnd["tq"] | "", "T") == 0);
  CHECK(receiptSignatureValid(autoEnd));

  // Exactly once: later checks and a restart write nothing more.
  CHECK(l.commitAutoEnd(at(overdueAt + 120), &created) == nullptr && !created);
  ledger::Ledger reloaded;
  CHECK(reloaded.begin(&store, identity()));
  CHECK(!reloaded.loan().active && reloaded.lastEvent() == 2);
  CHECK(reloaded.commitAutoEnd(at(overdueAt + 180), &created) == nullptr && !created);
  CHECK(store.files.size() == 3);

  // After the AUTO_END the owner's CHECK_OUT finds no loan; its booking stays used.
  ledger::CheckOut checkOut = {};
  checkOut.op = kOp2;
  checkOut.bookingId = kBookingId;
  CHECK(strcmp(reloaded.preflightCheckOut(&checkOut), "NO_ACTIVE_LOAN") == 0);
  ledger::CheckIn again = vectorCheckIn();
  again.op = kOp3;
  again.jti = kJti3;
  again.ticketExpiry = overdueAt + 600;
  JsonDocument result;
  CHECK(strcmp(reloaded.commitCheckIn(again, at(overdueAt + 200), &result, &created),
               "ALREADY_STARTED") == 0);

  // A full queue (200 unacknowledged events): no AUTO_END, the loan stays.
  MemoryStore full = checkedInStore();
  const size_t last = full.files["state"].find("\"last\":1,");
  CHECK(last != std::string::npos);
  full.files["state"].replace(last, 9, "\"last\":200,");
  ledger::Ledger fullLedger;
  CHECK(fullLedger.begin(&full, identity()));
  CHECK(strcmp(fullLedger.commitAutoEnd(at(overdueAt), &created), "STORAGE_FULL") == 0);
  CHECK(!created && fullLedger.loan().active);
  CHECK(fullLedger.commitAutoEnd(at(overdueAt, true, 1), &created) == nullptr && created);
  CHECK(!fullLedger.loan().active && fullLedger.lastEvent() == 201);

  // A write that fails (event file or state) leaves the loan, now and after a restart.
  for (int allowed = 0; allowed < 2; ++allowed) {
    MemoryStore failing = checkedInStore();
    const std::string before = failing.files["state"];
    ledger::Ledger f;
    CHECK(f.begin(&failing, identity()));
    failing.writesLeft = allowed;
    CHECK(strcmp(f.commitAutoEnd(at(overdueAt), &created), "STORAGE_ERROR") == 0);
    CHECK(!created && f.loan().active && f.lastEvent() == 1);
    CHECK(failing.files["state"] == before);
    failing.writesLeft = -1;
    ledger::Ledger restarted;
    CHECK(restarted.begin(&failing, identity()));
    CHECK(restarted.loan().active && failing.files.size() == 2);
    CHECK(restarted.commitAutoEnd(at(overdueAt), &created) == nullptr && created);
    CHECK(restarted.lastEvent() == 2 && !restarted.loan().active);
  }

  // Without records nothing happens.
  ledger::Ledger notStarted;
  CHECK(strcmp(notStarted.commitAutoEnd(at(overdueAt), &created), "STORAGE_ERROR") == 0);
  CHECK(strcmp(notStarted.commitAutoEnd(at(overdueAt), nullptr), "STORAGE_ERROR") == 0);
}

// A commit interrupted at any write leaves the old state, now and after a restart.
static void testLedgerAtomicity() {
  using namespace ledger_harness;
  const int64_t now = kBookingEnd + ledger::kOverdueGraceSeconds + 300;
  ledger::CheckIn next = vectorCheckIn();
  next.op = kOp2;
  next.jti = kJti2;
  next.bookingId = kBookingId + 1;
  next.bookingEnd = now + 3600;
  next.ticketExpiry = now + 600;
  // AUTO_END + CHECK_IN + state = 3 writes; fail each of them.
  for (int allowed = 0; allowed < 3; ++allowed) {
    MemoryStore store = checkedInStore();
    const std::string stateBefore = store.files["state"];
    ledger::Ledger l;
    CHECK(l.begin(&store, identity()));
    store.writesLeft = allowed;
    JsonDocument result;
    bool created = true;
    CHECK(strcmp(l.commitCheckIn(next, at(now), &result, &created), "STORAGE_ERROR") == 0);
    CHECK(!created && l.lastEvent() == 1 && l.loan().bookingId == kBookingId);
    CHECK(store.files["state"] == stateBefore);

    // Power loss here: the restart deletes the event files that were not committed.
    store.writesLeft = -1;
    store.files["e2.tmp"] = "partial";
    ledger::Ledger reloaded;
    CHECK(reloaded.begin(&store, identity()));
    CHECK(reloaded.lastEvent() == 1 && reloaded.loan().bookingId == kBookingId);
    CHECK(store.files.size() == 2 && store.has("state") && store.has("e1"));
    // And the same CHECK_IN then succeeds with the same event numbers.
    CHECK(reloaded.commitCheckIn(next, at(now), &result, &created) == nullptr);
    CHECK(created && result["receipt"]["en"] == 3 && result["related"][0]["en"] == 2);
  }
}

// Section 10.3, step 2: after the idempotency lookup a new CHECK_IN is checked against the
// ticket time and the clock first, then the queue capacity, then the other conditions.
static void testLedgerCheckInOrder() {
  using namespace ledger_harness;
  const ledger::CheckIn c = vectorCheckIn();
  JsonDocument result;
  bool created = false;

  // The ticket time is checked again after the PROOF; nothing is written.
  MemoryStore fresh;
  ledger::Ledger l;
  CHECK(l.begin(&fresh, identity()));
  const int64_t skew = 30;
  CHECK(strcmp(l.commitCheckIn(c, at(kTicketNbf - skew - 1), &result, &created),
               "TICKET_NOT_YET_VALID") == 0);
  CHECK(strcmp(l.commitCheckIn(c, at(kTicketExp + skew + 1), &result, &created),
               "TICKET_EXPIRED") == 0);
  CHECK(strcmp(l.commitCheckIn(c, at(kCheckInTime, true, 0, false), &result, &created),
               "TIME_UNTRUSTED") == 0);
  CHECK(!created && l.lastEvent() == 0 && !l.loan().active);
  // The edges of the window are allowed.
  CHECK(l.commitCheckIn(c, at(kTicketNbf - skew), &result, &created) == nullptr && created);
  const std::string committed = text(result["receipt"]);

  // A retry of the committed op gets its saved receipt even with an expired ticket or an
  // UNTRUSTED clock (section 9.3).
  CHECK(l.commitCheckIn(c, at(kTicketExp + 3600, true, 0, false), &result, &created) == nullptr);
  CHECK(!created && text(result["receipt"]) == committed && l.lastEvent() == 1);

  // A full queue answers STORAGE_FULL before TICKET_USED (and the other local conditions),
  // so that the phone may SYNC; after an acknowledgement the used ticket is found.
  MemoryStore full;
  full.files["state"] = std::string("{\"v\":1,\"last\":190,\"loan\":null,\"jtis\":[[\"") +
                        kTicketJti + "\"," + std::to_string(kTicketExp) + "]],\"ops\":[]}";
  ledger::Ledger used;
  CHECK(used.begin(&full, identity()));
  ledger::CheckIn again = c;
  again.op = kOp2;
  CHECK(strcmp(used.commitCheckIn(again, at(kCheckInTime), &result, &created),
               "STORAGE_FULL") == 0);
  CHECK(strcmp(used.commitCheckIn(again, at(kCheckInTime, true, 1), &result, &created),
               "TICKET_USED") == 0);
  // The clock comes before the capacity.
  CHECK(strcmp(used.commitCheckIn(again, at(kCheckInTime, true, 0, false), &result, &created),
               "TIME_UNTRUSTED") == 0);
  CHECK(!created && used.lastEvent() == 190);
}

static void testLedgerLimits() {
  using namespace ledger_harness;
  ledger::CheckIn c = vectorCheckIn();
  // Queue: 189 unacknowledged events are fine, 190 are not.
  MemoryStore store;
  store.files["state"] = "{\"v\":1,\"last\":189,\"loan\":null,\"jtis\":[],\"ops\":[]}";
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));
  CHECK(l.unacknowledged(0) == 189 && l.unacknowledged(189) == 0 && l.unacknowledged(500) == 0);
  CHECK(l.preflightCheckIn(c) == nullptr);
  store.files["state"] = "{\"v\":1,\"last\":190,\"loan\":null,\"jtis\":[],\"ops\":[]}";
  CHECK(l.begin(&store, identity()));
  // The capacity is checked after the PROOF, so the preflight lets the request through.
  CHECK(l.preflightCheckIn(c) == nullptr);
  JsonDocument result;
  bool created = false;
  CHECK(strcmp(l.commitCheckIn(c, at(kCheckInTime), &result, &created), "STORAGE_FULL") == 0);
  CHECK(l.commitCheckIn(c, at(kCheckInTime, true, 1), &result, &created) == nullptr);
  CHECK(created && result["receipt"]["en"] == 191);

  // A damaged state: not ready, every change refused.
  const std::vector<std::string> damaged = {
      "", "{", "[]", "{\"v\":2,\"last\":0,\"loan\":null,\"jtis\":[],\"ops\":[]}",
      "{\"v\":1,\"last\":-1,\"loan\":null,\"jtis\":[],\"ops\":[]}",
      "{\"v\":1,\"last\":0,\"loan\":null,\"ops\":[]}",
      "{\"v\":1,\"last\":1,\"loan\":{\"bid\":1},\"jtis\":[],\"ops\":[]}"};
  for (const std::string& state : damaged) {
    MemoryStore bad;
    bad.files["state"] = state;
    bad.files["e1"] = "{}";
    ledger::Ledger broken;
    CHECK(!broken.begin(&bad, identity()) && !broken.ready());
    CHECK(strcmp(broken.preflightCheckIn(c), "STORAGE_ERROR") == 0);
    CHECK(strcmp(broken.commitCheckIn(c, at(kCheckInTime), &result, &created), "STORAGE_ERROR") == 0);
    CHECK(bad.files.size() == 2 && bad.files["state"] == state);  // Nothing deleted.
  }
}

static void testLedgerPrune() {
  using namespace ledger_harness;
  // 250 acknowledged operations with their events, and 70 expired ticket IDs.
  std::string state = "{\"v\":1,\"last\":250,\"loan\":null,\"jtis\":[";
  for (int i = 0; i < 70; ++i) state += std::string(i ? "," : "") + "[\"j" + std::to_string(i) + "\",1000]";
  state += ",[\"fresh\",5000]],\"ops\":[";
  MemoryStore store;
  for (int en = 1; en <= 250; ++en) {
    char op[40];
    snprintf(op, sizeof(op), "00000000-0000-4000-8000-%012d", en);
    state += std::string(en > 1 ? "," : "") + "[\"" + op + "\"," + std::to_string(en) + ",\"I\"," +
             std::to_string(en) + ",0]";
    store.files["e" + std::to_string(en)] = "{\"r\":{}}";
  }
  state += "]}";
  store.files["state"] = state;
  ledger::Ledger l;
  CHECK(l.begin(&store, identity()));

  // Events up to 10 acknowledged: those operations are older than the newest 200 and go,
  // with their events; expired ticket IDs go down to the newest 64.
  CHECK(l.prune(10, 4000));
  JsonDocument parsed;
  deserializeJson(parsed, store.files["state"]);
  CHECK(parsed["ops"].size() == 240 && store.files.size() == 241);
  CHECK(!store.has("e10") && store.has("e11"));
  CHECK(parsed["jtis"].size() == ledger::kMinUsedJtis);  // The newest 64, fresh included.
  CHECK(strcmp(parsed["jtis"][63][0] | "", "fresh") == 0);

  // All acknowledged: the newest 200 operations stay with their events.
  CHECK(l.prune(250, 4000));
  deserializeJson(parsed, store.files["state"]);
  CHECK(parsed["ops"].size() == ledger::kOpLogKeep);
  CHECK(!store.has("e50") && store.has("e51") && store.has("e250"));
  ledger::Operation operation = {};
  CHECK(!l.findOperation("00000000-0000-4000-8000-000000000050", &operation));
  CHECK(l.findOperation("00000000-0000-4000-8000-000000000051", &operation));
  CHECK(l.lastEvent() == 250);  // Event numbers continue.

  // A failed write keeps everything.
  store.writesLeft = 0;
  CHECK(!l.prune(250, 100000));
  CHECK(store.has("e51"));

  // Factory reset.
  store.writesLeft = -1;
  CHECK(l.erase() && store.files.empty() && l.lastEvent() == 0 && !l.loan().active && l.ready());
}

static void runLedgerTests() {
  testLedgerVectorReceipt();
  testLedgerPreflight();
  testLedgerPreflightCheckOut();
  testLedgerQuery();
  testLedgerCheckOutCommitAndRetry();
  testLedgerAutoEnd();
  testLedgerAutoEndWithoutCheckIn();
  testLedgerAtomicity();
  testLedgerCheckInOrder();
  testLedgerLimits();
  testLedgerPrune();
}
