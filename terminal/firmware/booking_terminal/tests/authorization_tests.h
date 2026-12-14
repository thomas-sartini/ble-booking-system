// authorization_tests.h
//
// Tests for the CHECK_IN, CHECK_OUT and QUERY authorization (ticket, challenge, proof),
// included by host_tests.cpp after ledger_tests.h. The authorization runs with a fake clock
// and fake preflight checks. The PROOF signatures are made here with the device key of the
// vector file over the BLEBK4 string (the vector file still has BLEBK1 proofs). The request
// order inside a TLS session is tested in session_v4_tests.h.

#pragma once

#include <string>

#include "../src/protocol/authorization.h"
#include "../src/protocol/request_handler.h"

// A C string as std::string; nullptr gives "" (a failed check must not crash the tests).
static std::string orEmpty(const char* text) { return text == nullptr ? std::string() : text; }

namespace auth_harness {

// Fake clock and records.
int64_t now = kTicketNow;
bool trusted = true;
bool readable = true;
bool known = false;
const char* preflightResult = nullptr;
int preflightCalls = 0;
ledger::CheckIn lastPreflight = {};
std::string lastOp;
std::string lastJti;
// CHECK_OUT: the result of the fake records and the key they give.
const char* checkOutResult = nullptr;
int checkOutCalls = 0;
ledger::CheckOut lastCheckOut = {};
std::string lastCheckOutOp;
const char* checkOutKey = "device";
// QUERY: the result of the fake records and the booking they report for the op.
const char* queryResult = nullptr;
int queryCalls = 0;
std::string lastQueryOp;
// The challenge the fake RNG gives.
std::string challengeText = kChallengeB64u;

bool clock(int64_t* time, bool* isTrusted) {
  *time = now;
  *isTrusted = trusted;
  return readable;
}

bool knownOperation(const char* op) {
  (void)op;
  return known;
}

const char* preflight(const ledger::CheckIn& checkIn) {
  ++preflightCalls;
  lastPreflight = checkIn;
  lastOp = checkIn.op;
  lastJti = checkIn.jti;
  return preflightResult;
}

const char* preflightCheckOut(ledger::CheckOut* checkOut) {
  ++checkOutCalls;
  lastCheckOut = *checkOut;
  lastCheckOutOp = orEmpty(checkOut->op);
  const Bytes key = fromHex(keyVector(checkOutKey).hex);
  memcpy(checkOut->devicePublicKey, key.data(), key.size());
  return checkOutResult;
}

const char* preflightQuery(ledger::Query* query) {
  ++queryCalls;
  lastQueryOp = orEmpty(query->op);
  const Bytes key = fromHex(keyVector("device").hex);
  memcpy(query->devicePublicKey, key.data(), key.size());
  query->bookingId = kBookingId;
  return queryResult;
}

// A challenge of the vector file, then pseudo-random bytes.
void challengeRandom(uint8_t* output, size_t length) {
  const Bytes challenge = decodeB64u(challengeText.c_str());
  for (size_t i = 0; i < length; ++i) {
    if (i < challenge.size()) {
      output[i] = challenge[i];
    } else {
      testRandom(output + i, 1);
    }
  }
}

provisioning::BackendKey keys[2];

void reset() {
  now = kTicketNow;
  trusted = true;
  readable = true;
  known = false;
  preflightResult = nullptr;
  preflightCalls = 0;
  lastPreflight = {};
  lastOp.clear();
  lastJti.clear();
  checkOutResult = nullptr;
  checkOutCalls = 0;
  lastCheckOut = {};
  lastCheckOutOp.clear();
  checkOutKey = "device";
  queryResult = nullptr;
  queryCalls = 0;
  lastQueryOp.clear();
  challengeText = kChallengeB64u;
}

void begin(authorization::Authorization& a) {
  reset();
  keys[0] = backendKey("tk-old", "terminal");
  keys[1] = backendKey(kBackendKid, "backend");
  const authorization::Terminal terminal = {kVectorTid, kVectorRid, keys, 2};
  authorization::Hooks hooks = {};
  hooks.clock = clock;
  hooks.random = challengeRandom;
  hooks.knownOperation = knownOperation;
  hooks.preflightCheckIn = preflight;
  hooks.preflightCheckOut = preflightCheckOut;
  hooks.preflightQuery = preflightQuery;
  a.begin(terminal, hooks);
}

std::string authReq(const std::string& ticket, const char* op = "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f") {
  return std::string("{\"t\":\"AUTH_REQ\",\"op\":\"") + op +
         "\",\"act\":\"CHECK_IN\",\"ticket\":\"" + ticket + "\"}";
}

std::string checkOutReq(int64_t bid = kBookingId, const char* op = kCheckOutOp) {
  return std::string("{\"t\":\"AUTH_REQ\",\"op\":\"") + op +
         "\",\"act\":\"CHECK_OUT\",\"bid\":" + std::to_string(bid) + "}";
}

std::string queryReq(const char* op = "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f") {
  return std::string("{\"t\":\"AUTH_REQ\",\"op\":\"") + op + "\",\"act\":\"QUERY\"}";
}

std::string proofMessage(const char* sig, const char* op = "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f") {
  return std::string("{\"t\":\"PROOF\",\"op\":\"") + op + "\",\"sig\":\"" + sig + "\"}";
}

// Runs AUTH_REQ; returns the error code or "" and the challenge.
std::string request(authorization::Authorization& a, const std::string& json,
                    uint32_t nowMs = 1000, std::string* challenge = nullptr) {
  JsonDocument message;
  deserializeJson(message, json);
  char c[authorization::kChallengeText + 1] = {};
  const char* error = a.request(message.as<JsonObjectConst>(), nowMs, c);
  if (challenge != nullptr) *challenge = c;
  return error == nullptr ? "" : error;
}

std::string proof(authorization::Authorization& a, const std::string& json,
                  uint32_t nowMs = 2000, ledger::CheckIn* out = nullptr) {
  JsonDocument message;
  deserializeJson(message, json);
  const char* error = a.proof(message.as<JsonObjectConst>(), nowMs);
  if (out != nullptr) *out = a.checkIn();
  return error == nullptr ? "" : error;
}

// The app's side (section 4): signs
// BLEBK4|PROOF|<cb>|<c>|<op>|<act>|<bid>|<tid>|<rid>|<jti or -> with a key of the vector file.
// The terminal is built for NO_EXPORTER, so cb is "-".
std::string signProof(const std::string& challenge, const std::string& op, const char* act,
                      int64_t bid, const std::string& jti, const char* keyName = "device",
                      const char* cb = "-", int64_t tid = kVectorTid) {
  const std::string text = std::string("BLEBK4|PROOF|") + cb + "|" + challenge + "|" + op + "|" +
                           act + "|" + std::to_string(bid) + "|" + std::to_string(tid) + "|" +
                           std::to_string(kVectorRid) + "|" + jti;
  const Bytes key = fromHex(keyVector(keyName).privateHex);
  uint8_t signature[p256::kSignatureLength];
  if (!p256::sign(key.data(), reinterpret_cast<const uint8_t*>(text.data()), text.size(),
                            testRandom, signature)) {
    return "";
  }
  char out[b64u::encodedLength(sizeof(signature)) + 1];
  b64u::encode(signature, sizeof(signature), out, sizeof(out));
  return out;
}

// A valid PROOF signature for the CHECK_IN of the vector file (challenge kChallengeB64u).
std::string checkInSig(const char* keyName = "device", const char* cb = "-") {
  return signProof(kChallengeB64u, "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f", "CHECK_IN", kBookingId,
                   kTicketJti, keyName, cb);
}

// A valid PROOF signature for the CHECK_OUT of the vector file.
std::string checkOutSig() {
  return signProof(kCheckOutChallengeB64u, kCheckOutOp, "CHECK_OUT", kBookingId, "-");
}

// A valid PROOF signature for a QUERY of the CHECK_IN of the vector file: act QUERY, the
// saved bid and jti "-" (section 9.4).
std::string querySig(const char* keyName = "device") {
  return signProof(kChallengeB64u, "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f", "QUERY", kBookingId,
                   "-", keyName);
}

// The PROOF message of the CHECK_IN of the vector file.
std::string checkInProof() { return proofMessage(checkInSig().c_str()); }

}  // namespace auth_harness

static void testUuidAndKeyChecks() {
  using authorization::isUuid;
  CHECK(isUuid("5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f"));
  CHECK(!isUuid("5F0C3D1E-7A2B-4C9D-8E1F-0A3B5C7D9E2F"));  // uppercase
  CHECK(!isUuid("5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2"));   // too short
  CHECK(!isUuid("5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2ff"));  // too long
  CHECK(!isUuid("5f0c3d1e7a2b-4c9d-8e1f-0a3b5c7d9e2f-"));  // dash in the wrong place
  CHECK(!isUuid("5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2g"));
  CHECK(!isUuid(""));
  CHECK(!isUuid(nullptr));
  for (const KeyVector& key : kKeyVectors) {
    CHECK(p256::isValidPublicKey(fromHex(key.hex).data()));
  }
  for (const BadB64uVector& bad : kBadPublicKeyVectors) {
    Bytes key = decodeB64u(bad.input);
    key.resize(p256::kPublicKeyLength, 0);
    CHECK(!p256::isValidPublicKey(key.data()));
  }
}

// The CHECK_IN of the vector file: AUTH_REQ, CHALLENGE, PROOF.
static void testAuthorizationVector() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  std::string challenge;
  CHECK(request(a, kCheckInAuthReq, 1000, &challenge) == "");
  CHECK(challenge == kChallengeB64u);
  CHECK(a.pending());
  // The preflight gets the claims of the verified ticket.
  CHECK(preflightCalls == 1 && lastOp == "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f" &&
        lastJti == kTicketJti && lastPreflight.bookingId == kBookingId &&
        lastPreflight.bookingEnd == kBookingEnd && lastPreflight.ticketNotBefore == kTicketNbf &&
        lastPreflight.ticketExpiry == kTicketExp);
  CHECK(Bytes(lastPreflight.devicePublicKey,
              lastPreflight.devicePublicKey + p256::kPublicKeyLength) ==
        fromHex(keyVector("device").hex));

  ledger::CheckIn checkIn = {};
  CHECK(proof(a, checkInProof(), 1000 + 9999, &checkIn) == "");
  CHECK(!a.pending() && a.action() == authorization::Action::kCheckIn);
  CHECK(orEmpty(checkIn.op) == "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f");
  CHECK(orEmpty(checkIn.jti) == kTicketJti);
  CHECK(checkIn.bookingId == kBookingId && checkIn.bookingEnd == kBookingEnd &&
        checkIn.ticketNotBefore == kTicketNbf && checkIn.ticketExpiry == kTicketExp);
  // The challenge is used up: the same PROOF again is out of order.
  CHECK(proof(a, checkInProof(), 1000 + 9999) == "BAD_MESSAGE");
  // clear() wipes the request the result points into.
  a.clear();
  CHECK(checkIn.op != nullptr && orEmpty(checkIn.op).empty() && orEmpty(checkIn.jti).empty());
  CHECK(a.action() == authorization::Action::kNone);
}

// The CHECK_OUT of the vector file (proof variant check_out): no ticket, the key of the
// records, act CHECK_OUT and jti "-" in the PROOF string.
static void testCheckOutVector() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  challengeText = kCheckOutChallengeB64u;
  // An UNTRUSTED or unreadable clock does not matter (section 10.6).
  trusted = false;
  readable = false;
  std::string challenge;
  CHECK(request(a, checkOutReq(), 1000, &challenge) == "");
  CHECK(challenge == kCheckOutChallengeB64u && a.pending());
  CHECK(checkOutCalls == 1 && preflightCalls == 0 && lastCheckOutOp == kCheckOutOp &&
        lastCheckOut.bookingId == kBookingId);
  CHECK(proof(a, proofMessage(checkOutSig().c_str(), kCheckOutOp), 1000 + 9999) == "");
  CHECK(!a.pending() && a.action() == authorization::Action::kCheckOut);
  CHECK(orEmpty(a.checkOut().op) == kCheckOutOp && a.checkOut().bookingId == kBookingId);
  CHECK(Bytes(a.checkOut().devicePublicKey,
              a.checkOut().devicePublicKey + p256::kPublicKeyLength) ==
        fromHex(keyVector("device").hex));
  a.clear();
  CHECK(a.action() == authorization::Action::kNone && orEmpty(a.checkOut().op).empty());

  // The records refuse: no challenge.
  for (const char* code : {"NO_ACTIVE_LOAN", "OP_CONFLICT", "STORAGE_ERROR"}) {
    checkOutResult = code;
    CHECK_MSG(request(a, checkOutReq()) == code, code);
    CHECK(!a.pending() && a.action() == authorization::Action::kNone);
  }
  checkOutResult = nullptr;

  // The PROOF must be made with the key the records gave: another key (the loan of another
  // device), another bid or another challenge do not verify.
  checkOutKey = "terminal";
  CHECK(request(a, checkOutReq()) == "");
  CHECK(proof(a, proofMessage(checkOutSig().c_str(), kCheckOutOp)) == "PROOF_INVALID");
  checkOutKey = "device";
  CHECK(request(a, checkOutReq(kBookingId + 1)) == "");
  CHECK(proof(a, proofMessage(checkOutSig().c_str(), kCheckOutOp)) == "PROOF_INVALID");
  challengeText = kChallengeB64u;
  CHECK(request(a, checkOutReq()) == "");
  CHECK(proof(a, proofMessage(checkOutSig().c_str(), kCheckOutOp)) == "PROOF_INVALID");
  // The CHECK_IN signature of the same connection does not count as a CHECK_OUT proof.
  CHECK(request(a, checkOutReq(kBookingId, "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f")) == "");
  CHECK(proof(a, checkInProof()) == "PROOF_INVALID");
  CHECK(a.action() == authorization::Action::kNone);
}

// QUERY for the op of the CHECK_IN of the vector file: no ticket, no clock, the key and the
// booking saved with the operation, act QUERY and jti "-" in the PROOF string.
static void testQuery() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  trusted = false;
  readable = false;
  std::string challenge;
  CHECK(request(a, queryReq(), 1000, &challenge) == "");
  CHECK(challenge == kChallengeB64u && a.pending());
  CHECK(queryCalls == 1 && preflightCalls == 0 && checkOutCalls == 0 &&
        lastQueryOp == "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f");
  CHECK(proof(a, proofMessage(querySig().c_str()), 1000 + 9999) == "");
  CHECK(!a.pending() && a.action() == authorization::Action::kQuery);
  CHECK(orEmpty(a.query().op) == "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f" &&
        a.query().bookingId == kBookingId);
  a.clear();
  CHECK(a.action() == authorization::Action::kNone && orEmpty(a.query().op).empty());

  // The records do not know the op: no challenge.
  queryResult = "NOT_FOUND";
  CHECK(request(a, queryReq()) == "NOT_FOUND");
  CHECK(!a.pending() && a.action() == authorization::Action::kNone);
  queryResult = nullptr;

  // Another key, or the CHECK_IN signature of the same op, is no QUERY proof.
  CHECK(request(a, queryReq()) == "");
  CHECK(proof(a, proofMessage(querySig("terminal").c_str())) == "PROOF_INVALID");
  CHECK(request(a, queryReq()) == "");
  CHECK(proof(a, checkInProof()) == "PROOF_INVALID");
  CHECK(a.action() == authorization::Action::kNone);
}

static void testTicketRejections() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  for (const JwsVector& bad : kBadTicketJws) {
    CHECK_MSG(request(a, authReq(bad.jws)) == bad.expect, bad.id);
  }
  for (const TicketVector& bad : kBadTickets) {
    now = bad.now;
    CHECK_MSG(request(a, authReq(bad.jws)) == bad.expect, bad.id);
    CHECK(!a.pending());
  }
  CHECK(preflightCalls == 0);
  now = kTicketNow;

  // Time window of the vector file (section 10.2 step 5, 30 s skew).
  for (const TimeVector& check : kTicketTimeChecks) {
    now = check.now;
    const std::string expect = std::string(check.expect) == "valid" ? "" : check.expect;
    CHECK(request(a, authReq(kTicketJws)) == expect);
  }
  now = kTicketNow;

  // Longer than 1024 characters.
  CHECK(request(a, authReq(std::string(kTicketJws) + std::string(1100, 'A'))) == "TICKET_INVALID");
}

// First failure wins (section 10.2), and a retry skips the time checks (section 9.3).
static void testTicketCheckOrder() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  const auto ticket = [](const char* id) {
    for (const TicketVector& t : kBadTickets) {
      if (std::string(t.id) == id) return std::string(t.jws);
    }
    return std::string();
  };
  trusted = false;
  CHECK(request(a, authReq(kTicketJws)) == "TIME_UNTRUSTED");
  CHECK(request(a, authReq(ticket("ticket_wrong_tid"))) == "WRONG_TERMINAL");
  CHECK(request(a, authReq(ticket("ticket_act_check_out"))) == "TICKET_INVALID");
  now = kTicketExp + 31;
  CHECK(request(a, authReq(kTicketJws)) == "TIME_UNTRUSTED");
  trusted = true;
  readable = false;
  CHECK(request(a, authReq(kTicketJws)) == "TIME_UNTRUSTED");
  readable = true;
  // Expired is reported before an invalid dpk (step 5 before step 6).
  CHECK(request(a, authReq(ticket("ticket_dpk_invalid_point"))) == "TICKET_EXPIRED");

  // Known op: untrusted clock and expired ticket are fine, signature/terminal/dpk are not.
  known = true;
  trusted = false;
  CHECK(request(a, authReq(kTicketJws)) == "");
  CHECK(a.pending());
  CHECK(request(a, authReq(ticket("ticket_wrong_rid"))) == "WRONG_TERMINAL");
  CHECK(!a.pending());
  CHECK(request(a, authReq(ticket("ticket_dpk_invalid_point"))) == "TICKET_INVALID");
  CHECK(request(a, authReq(ticket("jws_payload_tampered"))) == "TICKET_INVALID");
  CHECK(request(a, authReq(ticket("ticket_expired"))) == "");
  // The preflight decides about the known op (OP_CONFLICT or go ahead).
  preflightResult = "OP_CONFLICT";
  CHECK(request(a, authReq(kTicketJws)) == "OP_CONFLICT");
  CHECK(!a.pending());
}

static void testPreflightErrors() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  for (const char* code : {"TICKET_USED", "ALREADY_STARTED", "RESOURCE_IN_USE", "DOOR_OPEN",
                           "STORAGE_FULL", "OP_CONFLICT", "STORAGE_ERROR", "TIME_UNTRUSTED"}) {
    preflightResult = code;
    CHECK_MSG(request(a, kCheckInAuthReq) == code, code);
    CHECK(!a.pending());
  }
  // The preflight is not asked when the ticket is wrong.
  preflightCalls = 0;
  CHECK(request(a, authReq(kBadTicketJws[0].jws)) == "TICKET_INVALID");
  CHECK(preflightCalls == 0);
}

static void testAuthRequestFormat() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  const std::string ticket = kTicketJws;
  const char* const bad[] = {
      "{\"t\":\"AUTH_REQ\",\"act\":\"CHECK_IN\",\"ticket\":\"x\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":5,\"act\":\"CHECK_IN\",\"ticket\":\"x\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5F0C3D1E-7A2B-4C9D-8E1F-0A3B5C7D9E2F\",\"act\":\"CHECK_IN\",\"ticket\":\"x\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"ticket\":\"x\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"CHECK_OUT\",\"ticket\":\"x\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"CHECK_IN\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"CHECK_IN\",\"ticket\":7}",
      // CHECK_OUT needs an integer bid, QUERY a valid op; the act is case-sensitive.
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"CHECK_OUT\",\"bid\":\"1234\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"CHECK_OUT\",\"bid\":1234.5}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5F0C3D1E-7A2B-4C9D-8E1F-0A3B5C7D9E2F\",\"act\":\"CHECK_OUT\",\"bid\":1234}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5F0C3D1E-7A2B-4C9D-8E1F-0A3B5C7D9E2F\",\"act\":\"QUERY\"}",
      "{\"t\":\"AUTH_REQ\",\"act\":\"QUERY\"}",
      "{\"t\":\"AUTH_REQ\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\",\"act\":\"check_out\",\"bid\":1234}",
  };
  for (const char* json : bad) CHECK_MSG(request(a, json) == "BAD_MESSAGE", json);
  CHECK(preflightCalls == 0 && checkOutCalls == 0 && queryCalls == 0);
  // Unknown fields are ignored (section 3.2).
  CHECK(request(a, "{\"t\":\"AUTH_REQ\",\"x\":1,\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\","
                   "\"act\":\"CHECK_IN\",\"ticket\":\"" + ticket + "\"}") == "");
}

static void testProofRejections() {
  using namespace auth_harness;
  authorization::Authorization a;
  begin(a);
  const std::string sig = checkInSig();

  // No challenge yet.
  CHECK(proof(a, checkInProof()) == "BAD_MESSAGE");

  struct Case {
    std::string message;
    uint32_t atMs;
    const char* expect;
  };
  std::vector<Case> cases = {
      {proofMessage(sig.c_str(), "11111111-2222-4333-8444-555555555555"), 2000, "BAD_MESSAGE"},
      {"{\"t\":\"PROOF\",\"op\":\"5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f\"}", 2000, "BAD_MESSAGE"},
      {proofMessage((sig + "A").c_str()), 2000, "BAD_MESSAGE"},
      {proofMessage(sig.substr(0, 84).c_str()), 2000, "BAD_MESSAGE"},
      {proofMessage((sig.substr(0, 85) + "=").c_str()), 2000, "BAD_MESSAGE"},
      // Another binding mode (an exporter value instead of "-"), the v1 string, another
      // terminal, another action, another key: section 8.3 and 9.4.
      {proofMessage(checkInSig("device", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").c_str()), 2000, "PROOF_INVALID"},
      {proofMessage(signProof(kChallengeB64u, "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f", "CHECK_IN",
                              kBookingId, kTicketJti, "device", "-", kVectorTid + 1).c_str()), 2000, "PROOF_INVALID"},
      {proofMessage(signProof(kChallengeB64u, "5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f", "CHECK_OUT",
                              kBookingId, kTicketJti).c_str()), 2000, "PROOF_INVALID"},
      {proofMessage(checkInSig("terminal").c_str()), 2000, "PROOF_INVALID"},
      // 10 s after the CHALLENGE.
      {proofMessage(sig.c_str()), 1000 + 10000, "CHALLENGE_EXPIRED"},
      // Expired is reported even for a malformed PROOF.
      {"{\"t\":\"PROOF\"}", 1000 + 10000, "CHALLENGE_EXPIRED"},
  };
  for (const BadSignatureVector& bad : kBadSignatureVectors) {
    if (std::string(bad.key) == "device") {
      cases.push_back({proofMessage(bad.signature), 2000, "PROOF_INVALID"});
    }
  }
  for (const Case& c : cases) {
    CHECK(request(a, kCheckInAuthReq, 1000) == "");
    CHECK(!a.expired(1000 + 9999) && a.expired(1000 + 10000) == true);
    CHECK_MSG(proof(a, c.message, c.atMs) == c.expect, c.message.c_str());
    // Used up: the correct PROOF does not work afterwards.
    CHECK(!a.pending());
    CHECK(proof(a, checkInProof(), 2000) == "BAD_MESSAGE");
  }

  // clear() deletes the challenge (end of the connection).
  CHECK(request(a, kCheckInAuthReq, 1000) == "");
  a.clear();
  CHECK(!a.pending() && !a.expired(1000 + 10000));
  CHECK(proof(a, checkInProof(), 2000) == "BAD_MESSAGE");
}

static void runAuthorizationTests() {
  testUuidAndKeyChecks();
  testAuthorizationVector();
  testCheckOutVector();
  testQuery();
  testTicketRejections();
  testTicketCheckOrder();
  testPreflightErrors();
  testAuthRequestFormat();
  testProofRejections();
}
