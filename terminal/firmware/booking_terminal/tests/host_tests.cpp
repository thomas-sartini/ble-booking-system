// host_tests.cpp
//
// Tests for the hardware-independent modules of the terminal firmware. Run them with
// run_host_tests.py, which creates vectors.h from tools/ble-ref/ble-test-vectors.json and builds
// mbedTLS for the crypto, TLS and session tests.

#include <stdio.h>
#include <string.h>

#include <string>
#include <vector>

#include "../src/ble/ble_uuid.h"
#include "../src/crypto/b64u.h"
#include "../src/setup/provisioning_bundle.h"
#include "vectors.h"

typedef std::vector<uint8_t> Bytes;

static int failures = 0;
static int checks = 0;

#define CHECK(condition)                                          \
  do {                                                            \
    ++checks;                                                     \
    if (!(condition)) {                                           \
      ++failures;                                                 \
      printf("FAIL %s:%d: %s\n", __func__, __LINE__, #condition); \
    }                                                             \
  } while (0)

// Like CHECK, and names the case (e.g. the vector ID) when it fails.
#define CHECK_MSG(condition, name)                                               \
  do {                                                                           \
    ++checks;                                                                    \
    if (!(condition)) {                                                          \
      ++failures;                                                                \
      printf("FAIL %s:%d [%s]: %s\n", __func__, __LINE__, (name), #condition);   \
    }                                                                            \
  } while (0)

static Bytes fromHex(const char* hex) {
  Bytes out;
  for (size_t i = 0; hex[i] != '\0'; i += 2) {
    unsigned value = 0;
    sscanf(hex + i, "%2x", &value);
    out.push_back(static_cast<uint8_t>(value));
  }
  return out;
}

static Bytes pattern(size_t length) {
  Bytes out(length);
  for (size_t i = 0; i < length; ++i) out[i] = static_cast<uint8_t>(i * 31 + 7);
  return out;
}

static void testUuid() {
  uint8_t out[ble_uuid::kLength];
  CHECK(ble_uuid::toLittleEndian("fd698d10-c5c7-429b-9fb3-18a41dd73998", out));
  CHECK(Bytes(out, out + sizeof(out)) == fromHex("9839d71da418b39f9b42c7c5108d69fd"));
  CHECK(!ble_uuid::toLittleEndian("", out));
  CHECK(!ble_uuid::toLittleEndian("fd698d10-c5c7-429b-9fb3-18a41dd7399", out));
  CHECK(!ble_uuid::toLittleEndian("fd698d10-c5c7-429b-9fb3-18a41dd7399g", out));
  CHECK(!ble_uuid::toLittleEndian("fd698d100c5c7-429b-9fb3-18a41dd73998", out));
}

static std::string encodeB64u(const Bytes& data) {
  std::vector<char> out(b64u::encodedLength(data.size()) + 1);
  if (!b64u::encode(data.data(), data.size(), out.data(), out.size())) return "<failed>";
  return std::string(out.data());
}

static bool decodeB64u(const std::string& text, Bytes* out) {
  out->assign(text.size(), 0);
  size_t length = 0;
  const bool ok = b64u::decode(text.data(), text.size(), out->data(), out->size(), &length);
  out->resize(length);
  return ok;
}

static void testB64uRfc4648() {
  // RFC 4648 section 10, without padding; '+' and '/' map to '-' and '_'.
  const char* const plain[] = {"", "f", "fo", "foo", "foob", "fooba", "foobar"};
  const char* const encoded[] = {"", "Zg", "Zm8", "Zm9v", "Zm9vYg", "Zm9vYmE", "Zm9vYmFy"};
  for (size_t i = 0; i < 7; ++i) {
    const Bytes data(plain[i], plain[i] + strlen(plain[i]));
    CHECK(encodeB64u(data) == encoded[i]);
    Bytes decoded;
    CHECK(decodeB64u(encoded[i], &decoded) && decoded == data);
  }
  CHECK(encodeB64u(fromHex("fbff")) == "-_8");
  Bytes decoded;
  CHECK(decodeB64u("-_8", &decoded) && decoded == fromHex("fbff"));
}

static void testB64uRoundTrip() {
  for (size_t length = 0; length <= 70; ++length) {
    const Bytes data = pattern(length);
    const std::string text = encodeB64u(data);
    CHECK(text.size() == b64u::encodedLength(length));
    Bytes decoded;
    CHECK(decodeB64u(text, &decoded) && decoded == data);
  }
}

static void testB64uVectors() {
  for (const KeyVector& key : kKeyVectors) {
    Bytes decoded(65);
    CHECK(b64u::decodeExact(key.b64u, decoded.data(), decoded.size()));
    CHECK(decoded == fromHex(key.hex));
    CHECK(encodeB64u(fromHex(key.hex)) == key.b64u);
    // A public key must have exactly 65 bytes.
    Bytes tooShort(64);
    CHECK(!b64u::decodeExact(key.b64u, tooShort.data(), tooShort.size()));
  }
  for (const BadB64uVector& bad : kBadB64uVectors) {
    Bytes decoded;
    const bool accepted = decodeB64u(bad.input, &decoded);
    if (accepted) printf("accepted invalid b64u vector %s\n", bad.id);
    CHECK(!accepted);
  }
}

static void testB64uLimits() {
  uint8_t out[2];
  size_t length = 99;
  CHECK(!b64u::decode("Zm9v", 4, out, sizeof(out), &length));  // 3 bytes do not fit
  CHECK(length == 0);
  CHECK(!b64u::decode("Zm\0v", 4, out, sizeof(out), &length));  // embedded zero
  char small[4];
  const uint8_t data[3] = {1, 2, 3};
  CHECK(!b64u::encode(data, sizeof(data), small, sizeof(small)));  // needs 5 chars
  CHECK(!b64u::decodeExact(nullptr, out, 1));
}

// ---------------------------------------------------------------------------
// Provisioning bundle
// ---------------------------------------------------------------------------

static const char* keyB64u(const char* name) {
  for (const KeyVector& key : kKeyVectors) {
    if (strcmp(key.name, name) == 0) return key.b64u;
  }
  return "";
}

// On the terminal mbedTLS checks the curve. Here only the valid keys of the vector file
// count as points, which is enough to test how the result is used.
static bool isKnownKey(const uint8_t publicKey[p256::kPublicKeyLength]) {
  for (const KeyVector& key : kKeyVectors) {
    if (Bytes(publicKey, publicKey + p256::kPublicKeyLength) == fromHex(key.hex)) return true;
  }
  return false;
}

static provisioning::TerminalConfig freshConfig() {
  provisioning::TerminalConfig config;
  memset(&config, 0, sizeof(config));
  strcpy(config.label, "Lending Station");
  return config;
}

// Runs a provision command and returns the error code, or "" on success.
static std::string provision(const std::string& json, provisioning::TerminalConfig* config,
                             int64_t* time) {
  JsonDocument document;
  if (deserializeJson(document, json) != DeserializationError::Ok) return "<bad test json>";
  const char* error = provisioning::readProvisionCommand(document.as<JsonObjectConst>(),
                                                         isKnownKey, config, time);
  return error == nullptr ? "" : error;
}

// A command with the given bundle fields; each argument replaces one field as raw JSON
// ("" leaves the field out).
static std::string command(const std::string& terminalId, const std::string& resourceId,
                           const std::string& backendKeys, const std::string& time,
                           const std::string& extra = "") {
  std::string bundle;
  const std::string fields[][2] = {{"terminalId", terminalId}, {"resourceId", resourceId},
                                   {"backendKeys", backendKeys}, {"time", time}};
  for (const auto& field : fields) {
    if (field[1].empty()) continue;
    if (!bundle.empty()) bundle += ",";
    bundle += "\"" + field[0] + "\":" + field[1];
  }
  return "{\"cmd\":\"provision\",\"bundle\":{" + bundle + "}" + extra + "}";
}

static std::string keyList(const std::string& kid, const std::string& publicKey) {
  return "[{\"kid\":\"" + kid + "\",\"publicKey\":\"" + publicKey + "\"}]";
}

static std::string validKeys() { return keyList("tk-test", keyB64u("backend")); }

static void testBundleValid() {
  provisioning::TerminalConfig config = freshConfig();
  int64_t time = 0;
  CHECK(provision(command("7", "3", validKeys(), "1795698000"), &config, &time) == "");
  CHECK(config.terminalId == 7);
  CHECK(config.resourceId == 3);
  CHECK(config.backendKeyCount == 1);
  CHECK(strcmp(config.backendKeys[0].kid, "tk-test") == 0);
  CHECK(Bytes(config.backendKeys[0].publicKey, config.backendKeys[0].publicKey + 65) ==
        fromHex(kKeyVectors[0].hex));
  CHECK(time == 1795698000);
  CHECK(strcmp(config.label, "Lending Station") == 0);  // no label: unchanged

  // Two keys (rotation), a label, large IDs and unknown fields.
  const std::string two = "[{\"kid\":\"tk-2026-11\",\"publicKey\":\"" +
                          std::string(keyB64u("backend")) + "\",\"x\":1},{\"kid\":\"tk-next\"," +
                          "\"publicKey\":\"" + keyB64u("device") + "\"}]";
  config = freshConfig();
  CHECK(provision(command("9007199254740993", "1", two, "1795698000",
                          ",\"label\":\"Box 01\",\"other\":true"),
                  &config, &time) == "");
  CHECK(config.terminalId == 9007199254740993LL);
  CHECK(config.backendKeyCount == 2);
  CHECK(strcmp(config.backendKeys[1].kid, "tk-next") == 0);
  CHECK(strcmp(config.label, "Box 01") == 0);
  config = freshConfig();
  CHECK(provision(command("7", "3", validKeys(), "1795698000",
                          ",\"label\":\"ABCDEFGHIJKLMNOPQRST\""),
                  &config, &time) == "");
  CHECK(strcmp(config.label, "ABCDEFGHIJKLMNOPQRST") == 0);
}

static void expectError(const std::string& json, const char* code) {
  provisioning::TerminalConfig config = freshConfig();
  const provisioning::TerminalConfig before = config;
  int64_t time = 42;
  const std::string error = provision(json, &config, &time);
  if (error != code) printf("expected %s, got '%s' for %s\n", code, error.c_str(), json.c_str());
  CHECK(error == code);
  // Nothing changes on an error.
  CHECK(memcmp(&config, &before, sizeof(config)) == 0);
  CHECK(time == 42);
}

static void testBundleErrors() {
  const std::string keys = validKeys();
  const char* t = "1795698000";
  expectError("{\"cmd\":\"provision\"}", "BAD_BUNDLE");
  expectError("{\"cmd\":\"provision\",\"bundle\":[]}", "BAD_BUNDLE");
  expectError("{\"cmd\":\"provision\",\"bundle\":\"x\"}", "BAD_BUNDLE");

  for (const char* id : {"", "0", "-1", "\"7\"", "7.0", "7.5", "true", "null", "{}"}) {
    expectError(command(id, "3", keys, t), "BAD_TERMINAL_ID");
    expectError(command("7", id, keys, t), "BAD_RESOURCE_ID");
  }

  for (const char* list : {"", "[]", "{}", "\"x\"", "[1]", "[[]]"}) {
    expectError(command("7", "3", list, t), "BAD_BACKEND_KEYS");
  }
  const std::string key = keyB64u("backend");
  const std::string three = "[" + keyList("a", key).substr(1, keyList("a", key).size() - 2) +
                            "," + keyList("b", key).substr(1, keyList("b", key).size() - 2) +
                            "," + keyList("c", key).substr(1, keyList("c", key).size() - 2) + "]";
  expectError(command("7", "3", three, t), "BAD_BACKEND_KEYS");

  for (const char* kid : {"", "TK-test", "tk_test", "tk test", "tk.test",
                          "abcdefghijklmnopqrstuvwxyz0123456"}) {
    expectError(command("7", "3", keyList(kid, key), t), "BAD_KID");
  }
  expectError(command("7", "3", "[{\"publicKey\":\"" + key + "\"}]", t), "BAD_KID");
  expectError(command("7", "3", "[{\"kid\":7,\"publicKey\":\"" + key + "\"}]", t), "BAD_KID");
  const std::string duplicate = "[{\"kid\":\"tk\",\"publicKey\":\"" + key +
                                "\"},{\"kid\":\"tk\",\"publicKey\":\"" + key + "\"}]";
  expectError(command("7", "3", duplicate, t), "DUPLICATE_KID");

  // 32 characters are allowed.
  provisioning::TerminalConfig config = freshConfig();
  int64_t time = 0;
  CHECK(provision(command("7", "3", keyList("abcdefghijklmnopqrstuvwxyz012345", key), t),
                  &config, &time) == "");

  expectError(command("7", "3", "[{\"kid\":\"tk\"}]", t), "BAD_PUBLIC_KEY");
  expectError(command("7", "3", "[{\"kid\":\"tk\",\"publicKey\":65}]", t), "BAD_PUBLIC_KEY");
  expectError(command("7", "3", keyList("tk", key + "="), t), "BAD_PUBLIC_KEY");
  expectError(command("7", "3", keyList("tk", key.substr(0, 86)), t), "BAD_PUBLIC_KEY");
  // A well-formed 65-byte value that is not a known point.
  std::string unknown = key;
  unknown[10] = unknown[10] == 'A' ? 'B' : 'A';
  expectError(command("7", "3", keyList("tk", unknown), t), "BAD_PUBLIC_KEY");

  for (const char* bad : {"", "\"1795698000\"", "1795698000.5", "1767225599", "4102444800",
                          "-1", "true"}) {
    expectError(command("7", "3", keys, bad), "BAD_TIME");
  }
  for (const char* label : {"\"\"", "\"ABCDEFGHIJKLMNOPQRSTU\"", "\"Box\\u00fc\"",
                            "\"Box\\n01\"", "\"Box\\u007f\"", "7", "true"}) {
    expectError(command("7", "3", keys, t, std::string(",\"label\":") + label), "BAD_LABEL");
  }
}

static void testLabelAndKidRules() {
  CHECK(provisioning::isValidLabel("Lending Station"));
  CHECK(provisioning::isValidLabel(" "));
  CHECK(provisioning::isValidLabel("~"));
  CHECK(!provisioning::isValidLabel(""));
  CHECK(!provisioning::isValidLabel("\x1f"));
  CHECK(!provisioning::isValidLabel("\x7f"));
  CHECK(!provisioning::isValidLabel("\xc3\xbc"));
  CHECK(provisioning::isValidKid("tk-2026-11"));
  CHECK(!provisioning::isValidKid("tk-2026-11 "));
}

// P-256 keys and signatures, SHA-256.
#include "crypto_tests.h"
// Backend-signed objects and clock rules.
#include "clock_tests.h"
// Durable records.
#include "ledger_tests.h"
// Ticket, challenge and proof of CHECK_IN, CHECK_OUT and QUERY.
#include "authorization_tests.h"
// TLS server certificate.
#include "tls_certificate_tests.h"
// BLE v4 transport: RFC 7464 records and TLS.
#include "transport_v4_tests.h"
// Session state machine over TLS and the request order.
#include "session_v4_tests.h"

int main() {
  runCryptoTests();
  runClockTests();
  runLedgerTests();
  runAuthorizationTests();
  runTlsCertificateTests();
  runTransportV4Tests();
  runSessionV4Tests();
  testBundleValid();
  testBundleErrors();
  testLabelAndKidRules();
  testB64uRfc4648();
  testB64uRoundTrip();
  testB64uVectors();
  testB64uLimits();
  testUuid();
  printf("%d checks, %d failures\n", checks, failures);
  return failures == 0 ? 0 : 1;
}
