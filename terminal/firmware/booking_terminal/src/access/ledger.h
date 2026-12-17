// ledger.h
//
// The durable records of the terminal (docs/specs/ble/protocol.md, sections 3.4, 9.3, 9.6 and
// 10.3 to 10.5):
//
//   loan            the active loan: booking, end time, device key, op of the check-in
//   event log       one signed receipt per event (CHECK_IN, CHECK_OUT, AUTO_END), numbered
//                   1, 2, 3, ...; kept until the backend has acknowledged it
//   operation log   op -> event, so that a retry of an op gets its saved receipt
//   used tickets    the jti of every ticket used for a check-in, until exp + 10 min
//
// The ledger answers the read-only preflight checks before the CHALLENGE, commits
// authenticated CHECK_INs (with an AUTO_END for an overdue loan) and CHECK_OUTs, ends an
// overdue loan on its own with an AUTO_END once the door is closed, returns
// saved receipts for retries and QUERY, hands out the unacknowledged receipts for SYNC and
// prunes what the backend has acknowledged.
//
// Storage layout (one flat folder, see Store):
//   state      {"v":1,"last":<en>,"loan":{...}|null,"jtis":[[jti,exp],...],
//               "ops":[[op,en,act,bid,relatedEn,dkid],...]}
//   e<en>      {"r":<receipt>,"dpk":"<b64u>"}   one file per event, never changed
// Every file is written atomically (temp file, fsync, rename). The state file is the commit
// point: event files are written first, and at startup files of events after "last" are
// deleted. A power loss therefore leaves either the old or the new state, never a mix.
//
// The ledger does not verify tickets, challenges or proofs (authorization.h does that
// before), and does not move the latch (access_control.h does that after a successful
// commit). No Arduino dependencies apart from ArduinoJson and mbedTLS, so the host tests in
// tests/ run it on an in-memory store.

#pragma once

#include <ArduinoJson.h>
#include <stdint.h>

#include <string>
#include <vector>

#include "../crypto/p256.h"

namespace ledger {

// Limits (contract section 3.4).
constexpr int64_t kQueueCapacity = 200;   // unacknowledged events
constexpr int64_t kCheckInLimit = 190;    // CHECK_IN refused from this queue length on
constexpr size_t kOpLogKeep = 200;        // acknowledged operations kept for retries
constexpr size_t kMinUsedJtis = 64;       // used ticket IDs kept at least
constexpr int64_t kJtiKeepSeconds = 600;  // used ticket IDs kept until exp + 10 min
constexpr int64_t kOverdueGraceSeconds = 900;  // section 10.4

constexpr size_t kMaxSyncReceipts = 3;     // receipts per SYNC_RESULT (section 9.6)
constexpr size_t kMaxMessageLength = 2048;  // longest JSON message (section 3.4)

constexpr size_t kIdLength = 36;    // UUID
constexpr size_t kDkidBytes = 16;   // dkid = the first 16 bytes of SHA-256(dpk)
constexpr size_t kDkidLength = 22;  // b64u of kDkidBytes

// File access. All names are plain, without folders.
class Store {
 public:
  virtual ~Store() {}
  // Reads a whole file. Returns false if it does not exist or cannot be read.
  virtual bool read(const char* name, std::string* data) = 0;
  // Replaces a file atomically: temp file, fsync, rename.
  virtual bool writeAtomic(const char* name, const std::string& data) = 0;
  virtual bool remove(const char* name) = 0;
  virtual bool list(std::vector<std::string>* names) = 0;
};

struct Identity {
  int64_t terminalId;
  int64_t resourceId;
  uint8_t privateKey[p256::kPrivateKeyLength];
  p256::RandomSource random;  // Blinds the signatures.
};

struct Loan {
  bool active;
  int64_t bookingId;
  char dkid[kDkidLength + 1];
  uint8_t devicePublicKey[p256::kPublicKeyLength];
  char op[kIdLength + 1];
  int64_t start;  // = ts of the CHECK_IN receipt
  int64_t end;    // bend of the ticket
};

// An authenticated CHECK_IN: ticket verified (section 10.2) and proof verified.
struct CheckIn {
  const char* op;
  const char* jti;
  int64_t bookingId;
  int64_t bookingEnd;       // bend
  int64_t ticketNotBefore;  // nbf, re-checked after the PROOF (section 10.3)
  int64_t ticketExpiry;     // exp, re-checked after the PROOF and kept in the used ticket store
  uint8_t devicePublicKey[p256::kPublicKeyLength];
};

// A CHECK_OUT request (AUTH_REQ carries op and bid, no ticket). The preflight fills in the
// device key that must sign the PROOF (section 9.4).
struct CheckOut {
  const char* op;
  int64_t bookingId;
  uint8_t devicePublicKey[p256::kPublicKeyLength];
};

// A QUERY request (AUTH_REQ carries only the op of an earlier CHECK_IN or CHECK_OUT). The
// preflight fills in the booking and the device key saved with that operation (section 9.4).
struct Query {
  const char* op;
  int64_t bookingId;
  uint8_t devicePublicKey[p256::kPublicKeyLength];
};

// What the terminal knows at the moment of the decision.
struct Conditions {
  int64_t now;
  bool clockTrusted;
  bool doorClosed;
  int64_t ack;  // highest acknowledged event number (0 = none)
};

// An entry of the operation log.
struct Operation {
  char act;  // 'I' CHECK_IN, 'O' CHECK_OUT
  int64_t eventNumber;
  int64_t bookingId;
  int64_t relatedEventNumber;  // AUTO_END created by this CHECK_IN, 0 = none
  char dkid[kDkidLength + 1];  // device key of the operation
};

// dkid = b64u(SHA-256(dpk)[0..16]) (contract section 3.1).
bool deviceKeyId(const uint8_t publicKey[p256::kPublicKeyLength],
                 char dkid[kDkidLength + 1]);

class Ledger {
 public:
  // Loads the state and deletes files of uncommitted events. Returns false if the state
  // exists but cannot be read; the terminal must then refuse every state change.
  bool begin(Store* store, const Identity& identity);
  bool ready() const { return ready_; }

  const Loan& loan() const { return loan_; }
  int64_t lastEvent() const { return lastEvent_; }
  // Number of events after `ack`, the highest acknowledged event number.
  int64_t unacknowledged(int64_t ack) const;
  // Overdue: clock TRUSTED and now > bend + 15 min (section 10.4).
  bool overdue(const Conditions& conditions) const;
  // Looks up `op` in the operation log. `operation` may be nullptr.
  bool findOperation(const char* op, Operation* operation) const;

  // --- Before the CHALLENGE (read-only) ---

  // CHECK_IN: a known op must describe the same check-in (act, bid, device key), otherwise
  // OP_CONFLICT. Loan, door, used ticket and capacity are checked by commitCheckIn(), after a
  // valid PROOF.
  const char* preflightCheckIn(const CheckIn& checkIn) const;

  // The checks before the challenge for a CHECK_OUT (section 9.3). A known op must be a
  // CHECK_OUT of the same bid (otherwise OP_CONFLICT); its PROOF key is the device key saved
  // with the operation. A new op needs an active loan of bid (otherwise NO_ACTIVE_LOAN); its
  // PROOF key is the device key of the loan. The clock does not matter (section 10.6). Fills
  // checkOut->devicePublicKey and returns nullptr if the CHECK_OUT may go ahead.
  const char* preflightCheckOut(CheckOut* checkOut);

  // QUERY: the op must be in the operation log (otherwise NOT_FOUND). Fills query->bookingId
  // and query->devicePublicKey with the values saved with the operation.
  const char* preflightQuery(Query* query);

  // --- After a valid PROOF ---

  // Executes an authenticated CHECK_IN (section 10.3): a known op returns its saved receipt
  // (no new event) or OP_CONFLICT. A new op is checked, in this order, against the ticket
  // time and the clock (TIME_UNTRUSTED, TICKET_NOT_YET_VALID, TICKET_EXPIRED), the queue
  // (STORAGE_FULL), the used tickets (TICKET_USED), the earlier check-ins of the booking
  // (ALREADY_STARTED) and the active loan (RESOURCE_IN_USE unless it is overdue, then
  // DOOR_OPEN if the door is open); then the receipt(s) are signed and everything is written
  // in one atomic step. An overdue loan is ended first with an AUTO_END event. On success
  // returns nullptr and fills `result` with {"receipt":{...}} and, after an AUTO_END, "related":[{...}];
  // `created` tells whether a new event was written (only then may the latch move).
  // On failure returns the error code (STORAGE_ERROR if the write failed) and changes nothing.
  const char* commitCheckIn(const CheckIn& checkIn, const Conditions& conditions,
                            JsonDocument* result, bool* created);

  // Executes an authenticated CHECK_OUT (section 10.3): a known op returns its saved receipt
  // or OP_CONFLICT; otherwise the active loan must still belong to the booking and the
  // device key (NO_ACTIVE_LOAN), the queue must have room (STORAGE_FULL) and the door must be
  // closed (DOOR_OPEN). Results as in commitCheckIn(); the latch may lock only when
  // `created` is true.
  const char* commitCheckOut(const CheckOut& checkOut, const Conditions& conditions,
                             JsonDocument* result, bool* created);

  // Ends an overdue loan without a request (T-120): writes one AUTO_END event (op "-",
  // jti "-") and clears the loan in one atomic step, like commitCheckOut(). Without an
  // overdue loan (no loan, not yet overdue or an UNTRUSTED clock) it does nothing and
  // returns nullptr with `created` false. Otherwise the queue must have room (STORAGE_FULL)
  // and the door must be closed (DOOR_OPEN); a failed write returns STORAGE_ERROR and changes
  // nothing. `created` tells whether the event was written (only then may the latch lock).
  const char* commitAutoEnd(const Conditions& conditions, bool* created);

  // QUERY: the saved receipt of the operation `op`, as in commitCheckIn(). Changes nothing.
  bool queryResult(const char* op, JsonDocument* result);
  // The saved receipt (and the related AUTO_END receipt) of an operation.
  bool savedResult(const Operation& operation, JsonDocument* result);

  // --- Upload to the backend ---

  // SYNC_RESULT with the oldest receipts after `ack`: at most kMaxSyncReceipts and within
  // kMaxMessageLength bytes of JSON. Returns false if an event cannot be read.
  bool pendingReceipts(int64_t ack, JsonDocument* reply);

  // Drops acknowledged events that the operation log no longer needs and expired ticket
  // IDs (section 10.5). Returns false if the write failed; nothing is lost then.
  bool prune(int64_t ack, int64_t now);

  // Deletes every record (factory reset).
  bool erase();

 private:
  const char* checkOperation(const CheckIn& checkIn, Operation* operation, bool* known) const;
  const char* checkConditionsCheckIn(const CheckIn& checkIn, const Conditions& conditions) const;
  bool readSavedKey(const Operation& operation, uint8_t publicKey[p256::kPublicKeyLength]);
  bool loadState(const std::string& text);
  bool buildReceipt(int64_t eventNumber, const char* op, const char* act, int64_t bookingId,
                    const char* dkid, const char* jti, int64_t time, bool trusted,
                    JsonObject receipt);
  bool readEvent(int64_t eventNumber, JsonDocument* event);
  void deleteUncommitted();

  Store* store_ = nullptr;
  Identity identity_ = {};
  bool ready_ = false;
  JsonDocument state_;
  Loan loan_ = {};
  int64_t lastEvent_ = 0;
};

}  // namespace ledger
