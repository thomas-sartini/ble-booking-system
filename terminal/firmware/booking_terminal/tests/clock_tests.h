// clock_tests.h
//
// Tests for jws, terminal_update and clock_policy, included by host_tests.cpp after
// session_tests.h. They use the ticket, update and negative vectors of
// tools/ble-ref/ble-test-vectors.json and tokens signed here with the TEST-ONLY backend key.

#pragma once

#include <string>

#include "../src/device/clock_policy.h"
#include "../src/protocol/jws.h"
#include "../src/protocol/terminal_update.h"

static provisioning::BackendKey backendKey(const char* kid, const char* keyName) {
  provisioning::BackendKey key;
  memset(&key, 0, sizeof(key));
  strncpy(key.kid, kid, sizeof(key.kid) - 1);
  const Bytes publicKey = fromHex(keyVector(keyName).hex);
  memcpy(key.publicKey, publicKey.data(), sizeof(key.publicKey));
  return key;
}

static std::string encodeText(const std::string& text) {
  std::string out(b64u::encodedLength(text.size()) + 1, '\0');
  b64u::encode(reinterpret_cast<const uint8_t*>(text.data()), text.size(), &out[0], out.size());
  out.resize(out.size() - 1);
  return out;
}

// A JWS with the given header and payload, signed with the TEST-ONLY backend key.
static std::string makeJws(const std::string& header, const std::string& payload) {
  const std::string input = encodeText(header) + "." + encodeText(payload);
  const Bytes key = fromHex(keyVector("backend").privateHex);
  uint8_t signature[p256::kSignatureLength];
  p256::sign(key.data(), reinterpret_cast<const uint8_t*>(input.data()), input.size(),
                       testRandom, signature);
  char text[b64u::encodedLength(sizeof(signature)) + 1];
  b64u::encode(signature, sizeof(signature), text, sizeof(text));
  return input + "." + text;
}

static std::string updateHeader() {
  return std::string("{\"alg\":\"ES256\",\"kid\":\"") + kBackendKid + "\",\"typ\":\"bk-update+jwt\"}";
}

static void testJwsVectors() {
  const provisioning::BackendKey keys[] = {backendKey("tk-old", "terminal"),
                                           backendKey(kBackendKid, "backend")};
  JsonDocument claims;
  CHECK(jws::verify(kTicketJws, jws::kMaxTicketLength, jws::kTypeTicket, keys, 2, &claims) ==
        jws::Result::kOk);
  CHECK(claims["bid"].as<int64_t>() == 1234 && claims["tid"].as<int64_t>() == kVectorTid);
  CHECK(jws::verify(kUpdateJws, jws::kMaxUpdateLength, jws::kTypeUpdate, keys, 2, &claims) ==
        jws::Result::kOk);
  // The key must be the one named by kid.
  CHECK(jws::verify(kUpdateJws, jws::kMaxUpdateLength, jws::kTypeUpdate, keys, 1, &claims) ==
        jws::Result::kUnknownKey);
  // Longer than the limit: rejected before decoding.
  const size_t ticketLength = strlen(kTicketJws);
  CHECK(jws::verify(kTicketJws, ticketLength - 1, jws::kTypeTicket, keys, 2, &claims) ==
        jws::Result::kFormat);
  CHECK(jws::verify(kTicketJws, ticketLength, jws::kTypeTicket, keys, 2, &claims) ==
        jws::Result::kOk);

  // Every JWS-level ticket error of the vector file is rejected.
  for (const JwsVector& v : kBadTicketJws) {
    const jws::Result result =
        jws::verify(v.jws, jws::kMaxTicketLength, jws::kTypeTicket, keys, 2, &claims);
    if (result == jws::Result::kOk) printf("  not rejected: %s\n", v.id);
    CHECK(result != jws::Result::kOk);
  }

  // Header rules.
  const std::string payload = "{\"tid\":7,\"iat\":1795698030,\"ack\":0}";
  const std::string kid = kBackendKid;
  const std::vector<std::string> badHeaders = {
      "{\"alg\":\"ES256\",\"kid\":\"" + kid + "\"}",
      "{\"alg\":\"ES256\",\"kid\":\"" + kid + "\",\"typ\":\"bk-update+jwt\",\"x\":1}",
      "{\"alg\":\"none\",\"kid\":\"" + kid + "\",\"typ\":\"bk-update+jwt\"}",
      "{\"alg\":\"ES256\",\"kid\":\"" + kid + "\",\"typ\":\"bk-ticket+jwt\"}",
      "{\"alg\":\"ES256\",\"kid\":7,\"typ\":\"bk-update+jwt\"}",
      "[\"ES256\"]",
      "not json",
  };
  for (const std::string& header : badHeaders) {
    CHECK(jws::verify(makeJws(header, payload).c_str(), jws::kMaxUpdateLength, jws::kTypeUpdate,
                      keys, 2, &claims) == jws::Result::kHeader);
  }
  CHECK(jws::verify(makeJws(updateHeader(), "[1]").c_str(), jws::kMaxUpdateLength,
                    jws::kTypeUpdate, keys, 2, &claims) == jws::Result::kPayload);
  CHECK(jws::verify(makeJws(updateHeader(), payload).c_str(), jws::kMaxUpdateLength,
                    jws::kTypeUpdate, keys, 2, &claims) == jws::Result::kOk);
  const std::vector<std::string> badTokens = {"", "a.b", "a.b.c.d", ".a.b", "a..b",
                                              std::string(kUpdateJws) + "=", "a b.c.d"};
  for (const std::string& token : badTokens) {
    CHECK(jws::verify(token.c_str(), jws::kMaxUpdateLength, jws::kTypeUpdate, keys, 2, &claims) !=
          jws::Result::kOk);
  }
  CHECK(jws::verify(nullptr, jws::kMaxUpdateLength, jws::kTypeUpdate, keys, 2, &claims) ==
        jws::Result::kFormat);
}

static void testUpdateVerification() {
  using terminal_update::Result;
  const provisioning::BackendKey keys[] = {backendKey(kBackendKid, "backend")};
  terminal_update::Update update = {-1, -1};
  CHECK(terminal_update::verifyAndParseSignedUpdate(kUpdateJws, kVectorTid, 0, keys, 1, &update) ==
        Result::kOk);
  CHECK(update.iat == kUpdateIat && update.ack == kUpdateAck);
  // Same iat again is fresh enough (iat >= last accepted), an older one is not.
  CHECK(terminal_update::verifyAndParseSignedUpdate(kUpdateJws, kVectorTid, kUpdateIat, keys, 1,
                                                    &update) == Result::kOk);
  update = {-1, -1};
  CHECK(terminal_update::verifyAndParseSignedUpdate(kUpdateJws, kVectorTid, kUpdateIat + 1, keys,
                                                    1, &update) == Result::kStale);
  CHECK(update.iat == -1 && update.ack == -1);  // Unchanged.
  CHECK(terminal_update::verifyAndParseSignedUpdate(kUpdateJws, kVectorTid + 1, 0, keys, 1,
                                                    &update) == Result::kWrongTerminal);

  // Negative vectors: all ignored.
  for (const JwsVector& v : kBadUpdateJws) {
    const Result result =
        terminal_update::verifyAndParseSignedUpdate(v.jws, kVectorTid, 0, keys, 1, &update);
    if (result == Result::kOk) printf("  not rejected: %s\n", v.id);
    CHECK(result != Result::kOk);
  }

  // Claim types and ranges.
  struct Case {
    const char* payload;
    Result expect;
  };
  const std::vector<Case> cases = {
      {"{\"tid\":7,\"iat\":1795698030,\"ack\":12}", Result::kOk},
      {"{\"tid\":7,\"iat\":1795698030,\"ack\":12,\"extra\":true}", Result::kOk},
      {"{\"tid\":7,\"iat\":1795698030}", Result::kInvalid},
      {"{\"tid\":7,\"ack\":0}", Result::kInvalid},
      {"{\"iat\":1795698030,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":\"7\",\"iat\":1795698030,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":7,\"iat\":1795698030.5,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":7,\"iat\":true,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":7,\"iat\":1795698030,\"ack\":-1}", Result::kInvalid},
      {"{\"tid\":7,\"iat\":1000,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":7,\"iat\":4102444800,\"ack\":0}", Result::kInvalid},
      {"{\"tid\":8,\"iat\":1795698030,\"ack\":0}", Result::kWrongTerminal},
  };
  for (const Case& c : cases) {
    const Result result = terminal_update::verifyAndParseSignedUpdate(
        makeJws(updateHeader(), c.payload).c_str(), kVectorTid, 0, keys, 1, &update);
    if (result != c.expect) printf("  update case failed: %s\n", c.payload);
    CHECK(result == c.expect);
  }
  CHECK(update.ack == 12);
}

static void testClockPolicy() {
  // Trust at boot.
  CHECK(clock_policy::trustedAtBoot(true, 1000, true, 1000));
  CHECK(clock_policy::trustedAtBoot(true, 1001, true, 1000));
  CHECK(!clock_policy::trustedAtBoot(true, 999, true, 1000));   // Set back while off.
  CHECK(!clock_policy::trustedAtBoot(false, 2000, true, 1000)); // Lost power or missing.
  CHECK(!clock_policy::trustedAtBoot(true, 2000, false, 0));    // Never set.

  // Ticket time checks of the vector file, and the order of the checks.
  for (const TimeVector& v : kTicketTimeChecks) {
    const char* code = clock_policy::checkTicketTime(true, v.now, kTicketNbf, kTicketExp);
    const std::string got = code == nullptr ? "valid" : code;
    if (got != v.expect) printf("  time check at %lld: %s\n", static_cast<long long>(v.now), got.c_str());
    CHECK(got == v.expect);
  }
  CHECK(strcmp(clock_policy::checkTicketTime(false, kTicketNbf, kTicketNbf, kTicketExp),
               "TIME_UNTRUSTED") == 0);
  CHECK(strcmp(clock_policy::checkTicketTime(false, 0, kTicketNbf, kTicketExp), "TIME_UNTRUSTED") == 0);

  // Correction: UNTRUSTED is set to iat, even backwards; TRUSTED only forward.
  int64_t target = 0;
  CHECK(clock_policy::correction(false, 5000, 4000, &target) && target == 4000);
  CHECK(clock_policy::correction(false, 4000, 5000, &target) && target == 5000);
  CHECK(clock_policy::correction(true, 4000, 5000, &target) && target == 5000);
  target = 0;
  CHECK(!clock_policy::correction(true, 5000, 5000, &target) && target == 0);
  CHECK(!clock_policy::correction(true, 5000, 4999, &target));
  CHECK(!clock_policy::correction(true, 5000, 1000, &target));  // Never backwards.

  CHECK(clock_policy::timeQuality(true) == 'T' && clock_policy::timeQuality(false) == 'U');
}

static void runClockTests() {
  testJwsVectors();
  testUpdateVerification();
  testClockPolicy();
}
