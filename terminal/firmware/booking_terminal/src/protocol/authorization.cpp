// authorization.cpp
//
// Implementation of the CHECK_IN, CHECK_OUT and QUERY authorization (see authorization.h).

#include "authorization.h"

#include <stdio.h>
#include <string.h>

#include <initializer_list>

#include "../device/clock_policy.h"
#include "jws.h"

namespace authorization {
namespace {

constexpr char kCheckIn[] = "CHECK_IN";
constexpr char kCheckOut[] = "CHECK_OUT";
constexpr char kQuery[] = "QUERY";
constexpr char kNoJti[] = "-";
// Channel binding of the proof (section 8.3). mbedTLS 2.28 has no RFC 9266 exporter, so the
// terminal is built for the NO_EXPORTER mode: cb is the literal "-". It is a build setting,
// never taken from the phone.
constexpr char kChannelBinding[] = "-";
// "BLEBK4|PROOF|" + cb + c + op + act + 3 integers + jti + separators, with room to spare.
constexpr size_t kProofStringSize = 320;

const char* actName(Action action) {
  switch (action) {
    case Action::kCheckIn:
      return kCheckIn;
    case Action::kCheckOut:
      return kCheckOut;
    case Action::kQuery:
      return kQuery;
    case Action::kNone:
      break;
  }
  return "";
}

// The string value of `field`, or nullptr if it is missing or not a string.
const char* text(JsonObjectConst object, const char* field) {
  const JsonVariantConst value = object[field];
  return value.is<const char*>() ? value.as<const char*>() : nullptr;
}

}  // namespace

bool isUuid(const char* text) {
  if (text == nullptr || strlen(text) != ledger::kIdLength) return false;
  for (size_t i = 0; i < ledger::kIdLength; ++i) {
    const char c = text[i];
    if (i == 8 || i == 13 || i == 18 || i == 23) {
      if (c != '-') return false;
    } else if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
      return false;
    }
  }
  return true;
}

void Authorization::begin(const Terminal& terminal, const Hooks& hooks) {
  clear();
  terminal_ = terminal;
  hooks_ = hooks;
}

const char* Authorization::request(JsonObjectConst message, uint32_t nowMs,
                                   char challenge[kChallengeText + 1]) {
  clear();
  const char* op = text(message, "op");
  const char* act = text(message, "act");
  if (!isUuid(op) || act == nullptr || challenge == nullptr) return "BAD_MESSAGE";
  if (strcmp(act, kCheckIn) != 0 && strcmp(act, kCheckOut) != 0 &&
      strcmp(act, kQuery) != 0) return "BAD_MESSAGE";
  memcpy(op_, op, ledger::kIdLength + 1);

  const char* error = nullptr;
  if (strcmp(act, kCheckIn) == 0) {
    error = requestCheckIn(message);
  } else if (strcmp(act, kCheckOut) == 0) {
    error = requestCheckOut(message);
  } else {
    error = requestQuery();
  }
  if (error == nullptr && hooks_.random == nullptr) error = "STORAGE_ERROR";
  if (error != nullptr) {
    clear();
    return error;
  }

  uint8_t value[kChallengeLength];
  hooks_.random(value, sizeof(value));
  const bool encoded = b64u::encode(value, sizeof(value), challenge_, sizeof(challenge_));
  p256::wipe(value, sizeof(value));
  if (!encoded) {
    clear();
    return "STORAGE_ERROR";
  }
  memcpy(challenge, challenge_, sizeof(challenge_));
  pending_ = true;
  issuedMs_ = nowMs;
  return nullptr;
}

const char* Authorization::requestCheckIn(JsonObjectConst message) {
  const char* ticket = text(message, "ticket");
  if (ticket == nullptr) return "BAD_MESSAGE";
  if (hooks_.clock == nullptr || hooks_.knownOperation == nullptr ||
      hooks_.preflightCheckIn == nullptr) {
    return "STORAGE_ERROR";
  }
  // A known op is a retry: no time checks (section 9.3).
  const char* error = checkTicket(ticket, hooks_.knownOperation(op_));
  if (error == nullptr) error = hooks_.preflightCheckIn(checkIn_);
  if (error == nullptr) action_ = Action::kCheckIn;
  return error;
}

// No ticket and no clock: the records decide and give the PROOF key (section 9.3, 9.4).
const char* Authorization::requestCheckOut(JsonObjectConst message) {
  if (!message["bid"].is<int64_t>()) return "BAD_MESSAGE";
  if (hooks_.preflightCheckOut == nullptr) return "STORAGE_ERROR";
  checkOut_.op = op_;
  checkOut_.bookingId = message["bid"].as<int64_t>();
  const char* error = hooks_.preflightCheckOut(&checkOut_);
  if (error == nullptr && !p256::isValidPublicKey(checkOut_.devicePublicKey)) {
    error = "STORAGE_ERROR";
  }
  if (error == nullptr) action_ = Action::kCheckOut;
  return error;
}

// Only the op: the records give the saved booking and the PROOF key (section 9.3, 9.4).
const char* Authorization::requestQuery() {
  if (hooks_.preflightQuery == nullptr) return "STORAGE_ERROR";
  query_.op = op_;
  const char* error = hooks_.preflightQuery(&query_);
  if (error == nullptr && !p256::isValidPublicKey(query_.devicePublicKey)) {
    error = "STORAGE_ERROR";
  }
  if (error == nullptr) action_ = Action::kQuery;
  return error;
}

// Section 10.2, see authorization.h. Fills checkIn_ and jti_ on success.
const char* Authorization::checkTicket(const char* token, bool knownOp) {
  JsonDocument claims;
  if (jws::verify(token, jws::kMaxTicketLength, jws::kTypeTicket, terminal_.backendKeys,
                  terminal_.backendKeyCount, &claims) != jws::Result::kOk) {
    return "TICKET_INVALID";
  }
  const JsonObjectConst c = claims.as<JsonObjectConst>();
  const char* jti = text(c, "jti");
  const char* act = text(c, "act");
  const char* dpk = text(c, "dpk");
  // Integers only: is<int64_t>() is false for floats, booleans and strings.
  for (const char* field : {"bid", "rid", "tid", "bend", "iat", "nbf", "exp"}) {
    if (!c[field].is<int64_t>()) return "TICKET_INVALID";
  }
  if (!isUuid(jti) || act == nullptr || dpk == nullptr) return "TICKET_INVALID";
  if (strcmp(act, kCheckIn) != 0) return "TICKET_INVALID";
  if (c["tid"].as<int64_t>() != terminal_.terminalId ||
      c["rid"].as<int64_t>() != terminal_.resourceId) {
    return "WRONG_TERMINAL";
  }
  if (!knownOp) {
    int64_t now = 0;
    bool trusted = false;
    if (!hooks_.clock(&now, &trusted)) trusted = false;
    // TIME_UNTRUSTED first, then the time window (steps 4 and 5).
    const char* error =
        clock_policy::checkTicketTime(trusted, now, c["nbf"].as<int64_t>(), c["exp"].as<int64_t>());
    if (error != nullptr) return error;
  }
  if (!b64u::decodeExact(dpk, checkIn_.devicePublicKey, sizeof(checkIn_.devicePublicKey)) ||
      !p256::isValidPublicKey(checkIn_.devicePublicKey)) {
    return "TICKET_INVALID";
  }
  memcpy(jti_, jti, ledger::kIdLength + 1);
  checkIn_.op = op_;
  checkIn_.jti = jti_;
  checkIn_.bookingId = c["bid"].as<int64_t>();
  checkIn_.bookingEnd = c["bend"].as<int64_t>();
  checkIn_.ticketNotBefore = c["nbf"].as<int64_t>();
  checkIn_.ticketExpiry = c["exp"].as<int64_t>();
  return nullptr;
}

const char* Authorization::proof(JsonObjectConst message, uint32_t nowMs) {
  if (!pending_) return "BAD_MESSAGE";
  // The challenge is used up by this PROOF, whatever the result.
  pending_ = false;
  const char* op = text(message, "op");
  const char* sigText = text(message, "sig");
  uint8_t signature[p256::kSignatureLength];
  const char* error = nullptr;
  if (nowMs - issuedMs_ >= kChallengeLifetimeMs) {
    error = "CHALLENGE_EXPIRED";
  } else if (op == nullptr || strcmp(op, op_) != 0 || sigText == nullptr ||
             !b64u::decodeExact(sigText, signature, sizeof(signature))) {
    error = "BAD_MESSAGE";
  } else if (!verifyProof(signature)) {
    error = "PROOF_INVALID";
  }
  p256::wipe(challenge_, sizeof(challenge_));
  p256::wipe(signature, sizeof(signature));
  if (error != nullptr) clear();
  return error;
}

// PROOF string (section 4): BLEBK4|PROOF|cb|c|op|act|bid|tid|rid|jti, signed by:
//   CHECK_IN    the ticket's dpk. For a known op, section 9.3 asks for the device key saved
//               with the operation: the preflight has compared dkid(dpk) with it, so it is
//               the same key.
//   CHECK_OUT   the key the preflight gave (of the loan or of the known op); jti "-".
//   QUERY       the key saved with the operation, bid of the operation; jti "-".
bool Authorization::verifyProof(const uint8_t signature[p256::kSignatureLength]) const {
  const uint8_t* key = nullptr;
  int64_t bookingId = 0;
  const char* jti = kNoJti;
  switch (action_) {
    case Action::kCheckIn:
      key = checkIn_.devicePublicKey;
      bookingId = checkIn_.bookingId;
      jti = jti_;
      break;
    case Action::kCheckOut:
      key = checkOut_.devicePublicKey;
      bookingId = checkOut_.bookingId;
      break;
    case Action::kQuery:
      key = query_.devicePublicKey;
      bookingId = query_.bookingId;
      break;
    case Action::kNone:
      return false;
  }
  char proofString[kProofStringSize];
  const int length =
      snprintf(proofString, sizeof(proofString), "BLEBK4|PROOF|%s|%s|%s|%s|%lld|%lld|%lld|%s",
               kChannelBinding, challenge_, op_, actName(action_),
               static_cast<long long>(bookingId), static_cast<long long>(terminal_.terminalId),
               static_cast<long long>(terminal_.resourceId), jti);
  return length > 0 && static_cast<size_t>(length) < sizeof(proofString) &&
         p256::verify(key, reinterpret_cast<const uint8_t*>(proofString),
                      static_cast<size_t>(length), signature);
}

bool Authorization::expired(uint32_t nowMs) const {
  return pending_ && nowMs - issuedMs_ >= kChallengeLifetimeMs;
}

void Authorization::clear() {
  pending_ = false;
  action_ = Action::kNone;
  issuedMs_ = 0;
  p256::wipe(challenge_, sizeof(challenge_));
  p256::wipe(op_, sizeof(op_));
  p256::wipe(jti_, sizeof(jti_));
  p256::wipe(&checkIn_, sizeof(checkIn_));
  p256::wipe(&checkOut_, sizeof(checkOut_));
  p256::wipe(&query_, sizeof(query_));
}

}  // namespace authorization
