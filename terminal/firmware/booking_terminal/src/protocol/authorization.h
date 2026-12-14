// authorization.h
//
// Authorization of CHECK_IN, CHECK_OUT and QUERY on the terminal (docs/specs/ble/protocol.md,
// sections 4, 9.3, 9.4 and 10.2): checks AUTH_REQ (and the ticket of a CHECK_IN), asks the
// records whether the action may happen, creates the CHALLENGE and checks the PROOF. The
// result is an authenticated request for the records (ledger::CheckIn, ledger::CheckOut or
// ledger::Query); executing it (atomic write, latch, feedback) happens in access_control.h.
//
// CHECK_IN, ticket checks, first failure wins (section 10.2):
//   1. JWS format, alg, typ, known kid, signature, claim types  -> TICKET_INVALID
//   2. act == CHECK_IN                                         -> TICKET_INVALID
//   3. own tid and rid                                         -> WRONG_TERMINAL
//   4. clock TRUSTED                                           -> TIME_UNTRUSTED
//   5. nbf - 30 <= now <= exp + 30          -> TICKET_NOT_YET_VALID / TICKET_EXPIRED
//   6. dpk is a point on P-256                                 -> TICKET_INVALID
// A retry of a known op skips steps 4 and 5 (section 9.3): it may carry an expired or used
// ticket and only gets its saved receipt. Then the preflight of the records runs (used jti,
// booking, loan, door, queue; for a known op only the comparison with the saved operation).
// The PROOF is verified with the dpk of the ticket.
//
// CHECK_OUT: AUTH_REQ carries `bid` instead of a ticket (section 11.2). There is no ticket
// and no clock check, so a CHECK_OUT also works with an UNTRUSTED clock and for a device
// the backend has revoked since the check-in (section 10.6). The preflight of the records
// decides (NO_ACTIVE_LOAN, OP_CONFLICT) and gives the key that must sign the PROOF: the
// device key of the loan, or for a known op the key saved with the operation (section 9.4).
// The PROOF string carries act CHECK_OUT, the bid of the request and jti "-".
//
// QUERY: AUTH_REQ carries only the op of an earlier CHECK_IN or CHECK_OUT (section 9.3). The
// records must know the op (NOT_FOUND) and give its booking and the device key saved with
// it; that key must sign the PROOF. The PROOF string carries act QUERY, the saved bid and
// jti "-". A QUERY never changes anything.
//
// The proof is verified in the NO_EXPORTER mode (cb "-", section 8.3): mbedTLS 2.28 has no
// TLS exporter, so the challenge alone binds the proof to this TLS connection; it is used
// once and dies with the connection.
//
// The clock, the records and the RNG are hooks, so that the host tests in tests/ can use a
// fake clock and a fake preflight. No Arduino dependencies.

#pragma once

#include <ArduinoJson.h>
#include <stddef.h>
#include <stdint.h>

#include "../access/ledger.h"
#include "../crypto/b64u.h"
#include "../crypto/p256.h"
#include "../setup/provisioning_bundle.h"

namespace authorization {

constexpr size_t kChallengeLength = 32;
constexpr size_t kChallengeText = b64u::encodedLength(kChallengeLength);
constexpr uint32_t kChallengeLifetimeMs = 10000;  // section 9.4

struct Hooks {
  // Current time (Unix seconds) and whether the clock is TRUSTED. Returns false if the clock
  // cannot be read; that counts as UNTRUSTED.
  bool (*clock)(int64_t* now, bool* trusted);
  // CSPRNG for the challenge.
  p256::RandomSource random;
  // True if `op` is in the operation log.
  bool (*knownOperation)(const char* op);
  // The read-only checks of the records before the CHALLENGE (access_control.h): nullptr if
  // the request may go ahead, otherwise the error code. The CHECK_OUT and QUERY checks also
  // fill in the device key that must sign the PROOF (and, for QUERY, the saved booking).
  const char* (*preflightCheckIn)(const ledger::CheckIn& checkIn);
  const char* (*preflightCheckOut)(ledger::CheckOut* checkOut);
  const char* (*preflightQuery)(ledger::Query* query);
};

// The provisioned terminal: own IDs and the backend keys that sign tickets.
struct Terminal {
  int64_t terminalId;
  int64_t resourceId;
  const provisioning::BackendKey* backendKeys;
  size_t backendKeyCount;
};

enum class Action : uint8_t { kNone, kCheckIn, kCheckOut, kQuery };

// True for a lowercase UUID in the 8-4-4-4-12 form (section 3.1).
bool isUuid(const char* text);

class Authorization {
 public:
  Authorization() = default;
  Authorization(const Authorization&) = delete;
  Authorization& operator=(const Authorization&) = delete;
  ~Authorization() { clear(); }

  // `terminal.backendKeys` must stay valid while the object is used.
  void begin(const Terminal& terminal, const Hooks& hooks);

  // AUTH_REQ with act CHECK_IN, CHECK_OUT or QUERY. Returns nullptr and the new challenge
  // (b64u) if the action may go ahead, otherwise the error code; BAD_MESSAGE for a missing
  // or malformed field or another act. A pending challenge is dropped first.
  const char* request(JsonObjectConst message, uint32_t nowMs, char challenge[kChallengeText + 1]);

  // PROOF for the pending challenge. Returns nullptr if the proof is valid: action() then
  // tells which of checkIn(), checkOut() and query() holds the authenticated request, until
  // the next request() or clear(). Otherwise BAD_MESSAGE (no challenge, wrong op or malformed
  // field), CHALLENGE_EXPIRED or PROOF_INVALID. The challenge is used up either way.
  const char* proof(JsonObjectConst message, uint32_t nowMs);

  Action action() const { return action_; }
  const ledger::CheckIn& checkIn() const { return checkIn_; }
  const ledger::CheckOut& checkOut() const { return checkOut_; }
  const ledger::Query& query() const { return query_; }

  // True while a challenge waits for its PROOF.
  bool pending() const { return pending_; }
  // True once the pending challenge is older than 10 s.
  bool expired(uint32_t nowMs) const;
  // Deletes the challenge and the request (end of the connection).
  void clear();

 private:
  const char* checkTicket(const char* token, bool knownOp);
  const char* requestCheckIn(JsonObjectConst message);
  const char* requestCheckOut(JsonObjectConst message);
  const char* requestQuery();
  bool verifyProof(const uint8_t signature[p256::kSignatureLength]) const;

  Terminal terminal_ = {};
  Hooks hooks_ = {};

  // The pending request, from AUTH_REQ until the PROOF (and after a valid PROOF until it has
  // been executed).
  bool pending_ = false;
  uint32_t issuedMs_ = 0;
  Action action_ = Action::kNone;
  char challenge_[kChallengeText + 1] = {};
  char op_[ledger::kIdLength + 1] = {};
  char jti_[ledger::kIdLength + 1] = {};
  ledger::CheckIn checkIn_ = {};
  ledger::CheckOut checkOut_ = {};
  ledger::Query query_ = {};
};

}  // namespace authorization
