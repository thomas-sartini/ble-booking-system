// access_control.cpp
//
// Implementation of the access logic and the latch rules (see access_control.h).

#include "access_control.h"

#include <Arduino.h>
#include <string.h>

#include "../config/terminal_config.h"
#include "../crypto/b64u.h"
#include "../device/box_hardware.h"
#include "../device/terminal_clock.h"
#include "../device/terminal_store.h"
#include "flash_store.h"

namespace access_control {
namespace {

// The warning blink reads the clock, so it is evaluated once a second only.
constexpr uint32_t kWarningCheckMs = 1000;

FlashStore store;
ledger::Ledger records;
// Kept for eraseRecords(), which reopens the ledger after a factory reset.
ledger::Identity identityCopy = {};
bool started = false;

// Set while there is no loan and the latch is not locked yet: lock once the door is closed.
bool pendingLock = false;

// Persisted in NVS (terminal_store::saveUpdateState) by every accepted UPDATE.
int64_t acknowledged = 0;
int64_t acceptedUpdateIat = 0;

bool warningShown = true;
uint32_t warningCheckedMs = 0;

// Automatic end of an overdue loan (T-120), checked once a second like the warning blink.
constexpr uint32_t kOverdueCheckMs = 1000;
uint32_t overdueCheckedMs = 0;
bool overdueWarning = false;    // overdue loan, door open: repeating door-open signal
uint32_t overdueSignalMs = 0;   // start of the last repetition
bool autoEndRetryWait = false;  // the last try failed: wait kAutoEndRetryMs
uint32_t autoEndFailedMs = 0;
const char* autoEndError = nullptr;  // logged once until it changes

void log(const char* message) {
  Serial.print("[access] ");
  Serial.println(message);
}

// What the terminal knows at the moment of a decision. A clock that cannot be read counts as
// UNTRUSTED.
ledger::Conditions conditions() {
  int64_t now = 0;
  const bool readable = terminal_clock::now(&now);
  return ledger::Conditions{now, readable && terminal_clock::trusted(), door::closed(),
                            acknowledged};
}

// The yellow warning blink of section 10.7.
bool warning(uint32_t nowMs) {
  if (nowMs - warningCheckedMs >= kWarningCheckMs) {
    warningCheckedMs = nowMs;
    const ledger::Conditions current = conditions();
    warningShown = !records.ready() || !current.clockTrusted ||
                   records.unacknowledged(current.ack) >= ledger::kCheckInLimit;
  }
  return warningShown || overdueWarning;
}

void stopOverdueWarning() {
  if (!overdueWarning) return;
  overdueWarning = false;
  log("Overdue warning stopped.");
}

// T-120: ends an overdue loan without a request. With the door open the box warns every
// kOverdueWarningPeriodMs and keeps the loan; once the door has been closed for
// kDoorStableMs the AUTO_END is committed and the latch locks (through pendingLock, so a
// door opened during the lock is handled as for every other lock). The latch never locks
// without a committed AUTO_END, so an UNTRUSTED clock, a full queue or a storage error leave
// the box open.
void handleOverdueLoan(uint32_t nowMs) {
  if (nowMs - overdueCheckedMs < kOverdueCheckMs) return;
  overdueCheckedMs = nowMs;
  const ledger::Conditions current = conditions();
  if (!records.ready() || !records.overdue(current)) {
    stopOverdueWarning();
    autoEndRetryWait = false;
    autoEndError = nullptr;
    return;
  }
  const int64_t bookingId = records.loan().bookingId;
  if (!current.doorClosed) {
    if (!overdueWarning) {
      overdueWarning = true;
      overdueSignalMs = nowMs - terminal_config::kOverdueWarningPeriodMs;
      Serial.printf("[access] Booking %lld is overdue and the door is open: warning until it "
                    "is closed.\n",
                    static_cast<long long>(bookingId));
    }
    if (nowMs - overdueSignalMs >= terminal_config::kOverdueWarningPeriodMs) {
      overdueSignalMs = nowMs;
      feedback::doorOpen(nowMs);
    }
    return;
  }
  stopOverdueWarning();
  if (autoEndRetryWait && nowMs - autoEndFailedMs < terminal_config::kAutoEndRetryMs) return;
  bool created = false;
  const char* error = records.commitAutoEnd(current, &created);
  if (error != nullptr) {
    autoEndRetryWait = true;
    autoEndFailedMs = nowMs;
    if (error != autoEndError) {
      autoEndError = error;
      Serial.printf("[access] AUTO_END of booking %lld failed (%s): the latch stays released, "
                    "next try in %lu s.\n",
                    static_cast<long long>(bookingId), error,
                    static_cast<unsigned long>(terminal_config::kAutoEndRetryMs / 1000));
    }
    return;
  }
  autoEndRetryWait = false;
  autoEndError = nullptr;
  if (!created) return;
  terminal_clock::saveLastSeen();
  pendingLock = true;
  Serial.printf("[access] AUTO_END booking %lld, event %lld: latch locks.\n",
                static_cast<long long>(bookingId), static_cast<long long>(records.lastEvent()));
}

// Moves the latch after a committed event and logs it. A repeated op only gets its saved
// receipt: then nothing moves.
void afterCommit(const char* act, int64_t bookingId, bool created, bool lock) {
  const uint32_t nowMs = millis();
  if (created) {
    pendingLock = false;
    if (lock) {
      latch::lock(nowMs);
    } else {
      latch::release(nowMs);
    }
    terminal_clock::saveLastSeen();
    Serial.printf("[access] %s booking %lld, event %lld: latch %s.\n", act,
                  static_cast<long long>(bookingId), static_cast<long long>(records.lastEvent()),
                  lock ? "locked" : "released");
  } else {
    Serial.printf("[access] %s repeated: saved receipt, latch not moved.\n", act);
  }
  feedback::success(nowMs);
}

}  // namespace

// ---------------------------------------------------------------------------
// Start and loop
// ---------------------------------------------------------------------------

void begin(const ledger::Identity* identity) {
  latch::begin();
  door::begin();
  feedback::begin();
  started = true;
  if (identity == nullptr) return;
  identityCopy = *identity;
  if (!store.begin()) {
    log("ERROR: LittleFS could not be mounted on the partition \"ffat\" of the default "
        "partition scheme.");
    return;
  }
  if (!records.begin(&store, *identity)) {
    log("ERROR: the records could not be read. Check-ins are refused, the latch stays as it is.");
    return;
  }
  // The acknowledgement survives a restart; an acknowledgement beyond the ledger (after a
  // factory reset) is ignored.
  int64_t savedIat = 0;
  int64_t savedAck = 0;
  if (terminal_store::loadUpdateState(&savedIat, &savedAck) && savedAck <= records.lastEvent()) {
    acceptedUpdateIat = savedIat;
    acknowledged = savedAck;
    int64_t now = 0;
    if (terminal_clock::now(&now)) records.prune(savedAck, now);
  }
  if (records.loan().active) {
    Serial.printf("[access] Active loan, booking %lld: latch released.\n",
                  static_cast<long long>(records.loan().bookingId));
    latch::release(millis());
  } else {
    pendingLock = true;
    // An open door must be able to close: release first, lock once it is closed.
    if (door::openNow()) latch::release(millis());
  }
}

void update(uint32_t nowMs) {
  if (!started) return;
  door::update(nowMs);
  latch::update(nowMs);
  if (latch::moving() && latch::target() == latch::Position::kLocked && door::openNow()) {
    latch::release(nowMs);
    // Needed after a CHECK_OUT: afterCommit() cleared pendingLock, and without it the latch
    // stayed released.
    pendingLock = true;
    feedback::doorOpen(nowMs);
    log("Door opened while locking: latch released, locks again once the door is closed.");
  }
  handleOverdueLoan(nowMs);
  if (pendingLock && !latch::moving()) {
    if (latch::target() == latch::Position::kLocked) {
      pendingLock = false;
      log("Latch locked.");
    } else if (door::closed() && records.ready() && !records.loan().active) {
      latch::lock(nowMs);
    }
  }
  feedback::update(nowMs, warning(nowMs));
}

// ---------------------------------------------------------------------------
// Read-only checks before the CHALLENGE
// ---------------------------------------------------------------------------

bool knownOperation(const char* op) {
  return records.ready() && records.findOperation(op, nullptr);
}

// The ticket time was checked by the authorization; the records compare a known op.
const char* preflightCheckIn(const ledger::CheckIn& checkIn) {
  return records.preflightCheckIn(checkIn);
}

const char* preflightCheckOut(ledger::CheckOut* checkOut) {
  return records.preflightCheckOut(checkOut);
}

const char* preflightQuery(ledger::Query* query) { return records.preflightQuery(query); }

// ---------------------------------------------------------------------------
// Authenticated requests
// ---------------------------------------------------------------------------

const char* checkIn(const ledger::CheckIn& checkIn, JsonDocument* result) {
  // The records check the ticket time again for a new op (section 10.3); a retry of a known
  // op only gets its saved receipt.
  bool created = false;
  const char* error = records.commitCheckIn(checkIn, conditions(), result, &created);
  if (error != nullptr) {
    signalRejection(error);
    return error;
  }
  afterCommit("CHECK_IN", checkIn.bookingId, created, false);
  return nullptr;
}

const char* checkOut(const ledger::CheckOut& checkOut, JsonDocument* result) {
  bool created = false;
  const char* error = records.commitCheckOut(checkOut, conditions(), result, &created);
  if (error != nullptr) {
    signalRejection(error);
    return error;
  }
  afterCommit("CHECK_OUT", checkOut.bookingId, created, true);
  return nullptr;
}

const char* query(const ledger::Query& query, JsonDocument* result) {
  return records.queryResult(query.op, result) ? nullptr : "STORAGE_ERROR";
}

bool applyVerifiedUpdate(const terminal_update::Update& update) {
  // Section 10.5: never older than the last accepted UPDATE, and the acknowledgement must
  // name an event that exists. Otherwise the whole update is ignored.
  if (!records.ready() || update.iat < acceptedUpdateIat || update.ack < 0 ||
      update.ack > records.lastEvent()) {
    return false;
  }
  const int64_t nextAck = update.ack > acknowledged ? update.ack : acknowledged;
  // The acknowledgement is persisted before anything is pruned.
  if (!terminal_clock::applyVerifiedTime(update.iat) ||
      !terminal_store::saveUpdateState(update.iat, nextAck)) {
    return false;
  }
  acceptedUpdateIat = update.iat;
  acknowledged = nextAck;
  int64_t now = 0;
  if (terminal_clock::now(&now)) records.prune(nextAck, now);
  return true;
}

bool sync(JsonDocument* reply) { return records.pendingReceipts(acknowledged, reply); }

void signalRejection(const char* code) {
  if (code != nullptr && strcmp(code, "DOOR_OPEN") == 0) {
    feedback::doorOpen(millis());
  } else {
    feedback::rejected(millis());
  }
  Serial.printf("[access] Rejected: %s\n", code != nullptr ? code : "?");
}

// ---------------------------------------------------------------------------
// State
// ---------------------------------------------------------------------------

int64_t lastEvent() { return records.lastEvent(); }

int64_t acknowledgedEvent() { return acknowledged; }

int64_t unacknowledgedEvents() { return records.unacknowledged(acknowledged); }

int64_t lastAcceptedUpdateIat() { return acceptedUpdateIat; }

bool eraseRecords() {
  if (!store.begin()) return false;
  // begin() only fails on a damaged state; erase() deletes it anyway.
  records.begin(&store, identityCopy);
  if (!records.erase()) return false;
  acknowledged = 0;
  pendingLock = started;
  return true;
}

// ---------------------------------------------------------------------------
// Development build: check-ins over USB without the app
// ---------------------------------------------------------------------------

#ifdef CHECKIN_FIXTURE_DEV

namespace {

// The TEST-ONLY device key of tools/ble-ref/ble-test-vectors.json (keys.device).
constexpr char kFixtureDeviceKey[] =
    "BIxhz3ckZFFCclt3UcZotR1N8XPUNJ7v3QCIoutn6y9hiOiB7bA2O5K6Ebc-wFckrJEVpaz7lbZ9MzTx8K_Mx-A";

void answer(JsonDocument& document) {
  serializeJson(document, Serial);
  Serial.println();
}

void answerError(const char* code) {
  JsonDocument document;
  document["ok"] = false;
  document["error"] = code;
  answer(document);
}

const char* latchName() {
  switch (latch::target()) {
    case latch::Position::kLocked:
      return "locked";
    case latch::Position::kReleased:
      return "released";
    default:
      return "unknown";
  }
}

void answerState() {
  JsonDocument document;
  document["ok"] = true;
  document["ready"] = records.ready();
  document["last"] = records.lastEvent();
  if (records.loan().active) {
    document["loan"]["bid"] = records.loan().bookingId;
    document["loan"]["end"] = records.loan().end;
  } else {
    document["loan"] = nullptr;
  }
  int64_t now = 0;
  document["now"] = terminal_clock::now(&now) ? now : -1;
  document["overdue"] = records.ready() && records.overdue(conditions());
  document["overdueWarning"] = overdueWarning;
  document["clock"] = terminal_clock::trusted() ? "trusted" : "untrusted";
  document["door"] = door::closed() ? "closed" : "open";
  document["latch"] = latchName();
  document["pendingLock"] = pendingLock;
  answer(document);
}

void answerErase() {
  if (!eraseRecords()) {
    answerError("STORAGE_FAILED");
    return;
  }
  JsonDocument document;
  document["ok"] = true;
  answer(document);
}

void answerCheckIn(JsonObjectConst command) {
  ledger::CheckIn request = {};
  request.op = command["op"] | "";
  request.jti = command["jti"] | "";
  request.bookingId = command["bid"] | static_cast<int64_t>(0);
  request.bookingEnd = command["bend"] | static_cast<int64_t>(0);
  request.ticketNotBefore = command["nbf"] | static_cast<int64_t>(0);
  request.ticketExpiry = command["exp"] | request.bookingEnd;
  if (strlen(request.op) != ledger::kIdLength || strlen(request.jti) != ledger::kIdLength ||
      request.bookingId <= 0 ||
      !b64u::decodeExact(kFixtureDeviceKey, request.devicePublicKey,
                         sizeof(request.devicePublicKey))) {
    answerError("BAD_COMMAND");
    return;
  }
  if (const char* error = preflightCheckIn(request)) {
    signalRejection(error);
    answerError(error);
    return;
  }
  JsonDocument result;
  if (const char* error = checkIn(request, &result)) {
    answerError(error);
    return;
  }
  JsonDocument document;
  document["ok"] = true;
  document["result"] = result;
  answer(document);
}

}  // namespace

bool handleFixtureCommand(const char* cmd, JsonObjectConst command) {
  if (strcmp(cmd, "testState") == 0) {
    answerState();
  } else if (strcmp(cmd, "testErase") == 0) {
    answerErase();
  } else if (strcmp(cmd, "testCheckIn") == 0) {
    answerCheckIn(command);
  } else if (strcmp(cmd, "testSync") == 0) {
    // The next SYNC_RESULT, e.g. to check an AUTO_END receipt without the app.
    JsonDocument reply;
    if (!sync(&reply)) {
      answerError("STORAGE_ERROR");
    } else {
      JsonDocument document;
      document["ok"] = true;
      document["result"] = reply;
      answer(document);
    }
  } else {
    return false;
  }
  return true;
}

#endif  // CHECKIN_FIXTURE_DEV

}  // namespace access_control
