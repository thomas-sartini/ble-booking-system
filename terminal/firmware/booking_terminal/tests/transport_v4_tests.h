// transport_v4_tests.h
//
// Tests for the BLE v4 transport layers below the session: RFC 7464 message delimitation
// (json_records.h) and the TLS 1.2 server (tls_server.h) against a real mbedTLS client that
// plays the app: it pins the terminal key, checks the certificate and exchanges records.
// Included by host_tests.cpp after tls_certificate_tests.h.

#pragma once

#include <string>
#include <vector>

#include "../src/session/json_records.h"
#include "../src/session/tls_server.h"
#include "mbedtls/ssl.h"

// ---------------------------------------------------------------------------
// RFC 7464 records
// ---------------------------------------------------------------------------

namespace records_harness {

// Pushes `bytes` in pieces of `step` and collects the messages; stops at a violation.
struct Outcome {
  std::vector<std::string> messages;
  bool violation = false;
};

Outcome feed(json_records::Reader& reader, const std::string& bytes, size_t step,
             uint32_t nowMs = 0) {
  Outcome outcome;
  size_t position = 0;
  while (position < bytes.size()) {
    const size_t piece = std::min(step, bytes.size() - position);
    size_t offset = 0;
    while (offset < piece) {
      size_t consumed = 0;
      const json_records::Result result = reader.push(
          reinterpret_cast<const uint8_t*>(bytes.data()) + position + offset, piece - offset,
          &consumed, nowMs);
      offset += consumed;
      if (result == json_records::Result::kMessage) {
        outcome.messages.push_back(std::string(reader.body(), reader.length()));
      } else if (result == json_records::Result::kViolation) {
        outcome.violation = true;
        return outcome;
      }
    }
    position += piece;
  }
  return outcome;
}

std::string record(const std::string& body) { return "\x1e" + body + "\n"; }

}  // namespace records_harness

static void testRecordsSplitAndCoalesce() {
  using namespace records_harness;
  const std::string stream = record("{\"t\":\"HELLO\",\"v\":4}") + record("{\"a\":\"\xc3\xa4\"}") +
                             record(std::string("{\"x\":\"") + std::string(2040, 'y') + "\"}");
  for (size_t step : {size_t(1), size_t(2), size_t(7), size_t(64), size_t(5000)}) {
    json_records::Reader reader;
    const Outcome outcome = feed(reader, stream, step);
    CHECK_MSG(!outcome.violation && outcome.messages.size() == 3, std::to_string(step).c_str());
    if (outcome.messages.size() == 3) {
      CHECK(outcome.messages[0] == "{\"t\":\"HELLO\",\"v\":4}");
      CHECK(outcome.messages[2].size() == 2048);
    }
  }
}

static void testRecordsViolations() {
  using namespace records_harness;
  const std::vector<std::pair<std::string, std::string>> bad = {
      {"no separator", "{\"t\":1}\n"},
      {"garbage between", record("{}") + "x" + record("{}")},
      {"empty body", record("")},
      {"CR inside", "\x1e{\"t\":\r1}\n"},
      {"second RS inside", "\x1e{\"t\":\x1e" "1}\n"},
      {"too long", record(std::string(2049, 'a'))},
      {"invalid UTF-8", record("{\"a\":\"\xff\"}")},
      {"overlong UTF-8", record("{\"a\":\"\xc0\xaf\"}")},
      {"surrogate", record("{\"a\":\"\xed\xa0\x80\"}")},
      {"truncated UTF-8", record("{\"a\":\"\xe2\x82\"}")},
  };
  for (const auto& entry : bad) {
    json_records::Reader reader;
    CHECK_MSG(feed(reader, entry.second, 3).violation, entry.first.c_str());
  }
  // Exactly 2048 bytes are fine.
  json_records::Reader reader;
  CHECK(feed(reader, record(std::string(2048, 'a')), 100).messages.size() == 1);
  // A message must be complete 2 s after its separator.
  json_records::Reader slow;
  CHECK(feed(slow, "\x1e{\"t\"", 10, 1000).messages.empty());
  CHECK(!slow.timedOut(1000 + 1999) && slow.timedOut(1000 + 2000));
  json_records::Reader idle;
  CHECK(!idle.timedOut(100000));
}

static void testRecordsFrame() {
  uint8_t out[2100];
  size_t written = 0;
  CHECK(json_records::frame("{\"t\":1}", 7, out, sizeof(out), &written) && written == 9 &&
        out[0] == 0x1e && out[8] == 0x0a && memcmp(out + 1, "{\"t\":1}", 7) == 0);
  CHECK(!json_records::frame("", 0, out, sizeof(out), &written));
  CHECK(!json_records::frame("{\"t\":\n1}", 8, out, sizeof(out), &written));
  CHECK(!json_records::frame("{\"t\":1}", 7, out, 8, &written));
  const std::string big(2049, 'a');
  CHECK(!json_records::frame(big.data(), big.size(), out, sizeof(out), &written));
}

// ---------------------------------------------------------------------------
// TLS 1.2 server against an mbedTLS client
// ---------------------------------------------------------------------------

namespace tls_harness {

// The client side of an in-memory pipe.
struct Client {
  mbedtls_ssl_config config;
  mbedtls_ssl_context ssl;
  std::vector<uint8_t> inbox;   // from the server
  std::vector<uint8_t> outbox;  // to the server
};

int clientSend(void* context, const unsigned char* data, size_t length) {
  Client* client = static_cast<Client*>(context);
  client->outbox.insert(client->outbox.end(), data, data + length);
  return static_cast<int>(length);
}

int clientReceive(void* context, unsigned char* data, size_t length) {
  Client* client = static_cast<Client*>(context);
  if (client->inbox.empty()) return MBEDTLS_ERR_SSL_WANT_READ;
  const size_t count = std::min(length, client->inbox.size());
  memcpy(data, client->inbox.data(), count);
  client->inbox.erase(client->inbox.begin(), client->inbox.begin() + count);
  return static_cast<int>(count);
}

int clientRandom(void*, unsigned char* output, size_t length) {
  testRandom(output, length);
  return 0;
}

struct ClientOptions {
  int minorVersion = MBEDTLS_SSL_MINOR_VERSION_3;
  int cipherSuite = MBEDTLS_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256;
  bool extendedMasterSecret = true;
};


void setupClient(Client& client, const ClientOptions& options, int* suites) {
  mbedtls_ssl_config_init(&client.config);
  mbedtls_ssl_init(&client.ssl);
  mbedtls_ssl_config_defaults(&client.config, MBEDTLS_SSL_IS_CLIENT, MBEDTLS_SSL_TRANSPORT_STREAM,
                              MBEDTLS_SSL_PRESET_DEFAULT);
  mbedtls_ssl_conf_min_version(&client.config, 3, options.minorVersion);
  mbedtls_ssl_conf_max_version(&client.config, 3, options.minorVersion);
  suites[0] = options.cipherSuite;
  suites[1] = 0;
  mbedtls_ssl_conf_ciphersuites(&client.config, suites);
  mbedtls_ssl_conf_extended_master_secret(
      &client.config, options.extendedMasterSecret ? MBEDTLS_SSL_EXTENDED_MS_ENABLED
                                                   : MBEDTLS_SSL_EXTENDED_MS_DISABLED);
  // The app pins the key itself (section 8.2); the test checks it after the handshake.
  mbedtls_ssl_conf_authmode(&client.config, MBEDTLS_SSL_VERIFY_NONE);
  mbedtls_ssl_conf_rng(&client.config, clientRandom, nullptr);
  mbedtls_ssl_setup(&client.ssl, &client.config);
  mbedtls_ssl_set_bio(&client.ssl, &client, clientSend, clientReceive, nullptr);
}

void freeClient(Client& client) {
  mbedtls_ssl_free(&client.ssl);
  mbedtls_ssl_config_free(&client.config);
}

// Moves bytes both ways in pieces of `chunk` until neither side makes progress.
void pump(Client& client, tls_server::Server& server, size_t chunk = 64) {
  for (int round = 0; round < 2000; ++round) {
    bool progress = false;
    if (client.ssl.state != MBEDTLS_SSL_HANDSHAKE_OVER) {
      mbedtls_ssl_handshake_step(&client.ssl);
    }
    if (!client.outbox.empty()) {
      const size_t count = std::min(chunk, client.outbox.size());
      if (!server.receive(client.outbox.data(), count)) return;
      client.outbox.erase(client.outbox.begin(), client.outbox.begin() + count);
      progress = true;
    }
    server.update();
    uint8_t buffer[512];
    const size_t taken = server.takeOutput(buffer, std::min(chunk, sizeof(buffer)));
    if (taken > 0) {
      client.inbox.insert(client.inbox.end(), buffer, buffer + taken);
      progress = true;
    }
    if (!progress && client.ssl.state == MBEDTLS_SSL_HANDSHAKE_OVER) return;
    if (!progress && server.status() == tls_server::Status::kFailed) {
      // Let the client read the alert.
      if (client.ssl.state != MBEDTLS_SSL_HANDSHAKE_OVER) mbedtls_ssl_handshake_step(&client.ssl);
      return;
    }
  }
}

bool beginServer(tls_server::Server& server, std::vector<uint8_t>* certificate = nullptr) {
  const Bytes privateKey = fromHex(keyVector("terminal").privateHex);
  const Bytes publicKey = fromHex(keyVector("terminal").hex);
  uint8_t der[tls_certificate::kMaxDerLength];
  size_t length = 0;
  if (!tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, kCheckInTime,
                               testRandom, der, sizeof(der), &length)) {
    return false;
  }
  if (certificate != nullptr) certificate->assign(der, der + length);
  return server.begin(der, length, privateKey.data(), publicKey.data(), testRandom);
}

// The app's pin check: the peer certificate's key equals the expected terminal key.
bool peerKeyMatches(const Client& client, const char* keyName) {
  const mbedtls_x509_crt* peer = mbedtls_ssl_get_peer_cert(&client.ssl);
  if (peer == nullptr) return false;
  const mbedtls_ecp_keypair* pair = mbedtls_pk_ec(peer->pk);
  uint8_t point[65];
  size_t length = 0;
  if (mbedtls_ecp_point_write_binary(&pair->grp, &pair->Q, MBEDTLS_ECP_PF_UNCOMPRESSED, &length,
                                     point, sizeof(point)) != 0) {
    return false;
  }
  return Bytes(point, point + length) == fromHex(keyVector(keyName).hex);
}

}  // namespace tls_harness

static void testTlsHandshakeAndData() {
  using namespace tls_harness;
  tls_server::Server server;
  CHECK(beginServer(server));
  CHECK(server.open() && server.status() == tls_server::Status::kHandshaking);
  Client client;
  int suites[2];
  setupClient(client, ClientOptions(), suites);
  pump(client, server, 7);
  CHECK(client.ssl.state == MBEDTLS_SSL_HANDSHAKE_OVER);
  CHECK(server.status() == tls_server::Status::kOpen);
  CHECK(std::string(mbedtls_ssl_get_version(&client.ssl)) == "TLSv1.2");
  CHECK(std::string(mbedtls_ssl_get_ciphersuite(&client.ssl)) ==
        "TLS-ECDHE-ECDSA-WITH-AES-128-GCM-SHA256");
  // The app pins the terminal key: right key matches, another does not.
  CHECK(peerKeyMatches(client, "terminal"));
  CHECK(!peerKeyMatches(client, "device"));

  // Application data both ways, in RFC 7464 records.
  const std::string hello = "\x1e{\"t\":\"HELLO\",\"v\":4}\n";
  CHECK(mbedtls_ssl_write(&client.ssl, reinterpret_cast<const unsigned char*>(hello.data()),
                          hello.size()) == static_cast<int>(hello.size()));
  pump(client, server);
  uint8_t plain[256];
  const size_t got = server.read(plain, sizeof(plain));
  CHECK(std::string(reinterpret_cast<char*>(plain), got) == hello);
  const std::string answer = "\x1e{\"t\":\"HELLO_ACK\",\"v\":4,\"tid\":7,\"rid\":3}\n";
  CHECK(server.write(reinterpret_cast<const uint8_t*>(answer.data()), answer.size()));
  pump(client, server);
  unsigned char received[256];
  const int read = mbedtls_ssl_read(&client.ssl, received, sizeof(received));
  CHECK(read > 0 && std::string(reinterpret_cast<char*>(received), read) == answer);

  // A changed ciphertext byte: integrity failure, the server fails.
  CHECK(mbedtls_ssl_write(&client.ssl, reinterpret_cast<const unsigned char*>(hello.data()),
                          hello.size()) > 0);
  client.outbox[client.outbox.size() - 3] ^= 0x01;
  server.receive(client.outbox.data(), client.outbox.size());
  client.outbox.clear();
  server.read(plain, sizeof(plain));
  CHECK(server.status() == tls_server::Status::kFailed);

  // close() wipes everything; a new open() needs a new full handshake.
  server.close();
  CHECK(server.status() == tls_server::Status::kIdle && server.pendingOutput() == 0);
  freeClient(client);
}

static void testTlsCloseNotify() {
  using namespace tls_harness;
  tls_server::Server server;
  CHECK(beginServer(server) && server.open());
  Client client;
  int suites[2];
  setupClient(client, ClientOptions(), suites);
  pump(client, server);
  CHECK(server.status() == tls_server::Status::kOpen);
  mbedtls_ssl_close_notify(&client.ssl);
  pump(client, server);
  uint8_t plain[16];
  CHECK(server.read(plain, sizeof(plain)) == 0 && server.status() == tls_server::Status::kClosed);
  freeClient(client);
}

static void testTlsRefusedClients() {
  using namespace tls_harness;
  struct Case {
    const char* name;
    ClientOptions options;
  };
  std::vector<Case> cases;
  ClientOptions noEms;
  noEms.extendedMasterSecret = false;
  cases.push_back({"no extended master secret", noEms});
  ClientOptions otherSuite;
  otherSuite.cipherSuite = MBEDTLS_TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384;
  cases.push_back({"other cipher suite", otherSuite});
  ClientOptions cbc;
  cbc.cipherSuite = MBEDTLS_TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256;
  cases.push_back({"CBC suite", cbc});
  for (const Case& c : cases) {
    tls_server::Server server;
    CHECK(beginServer(server) && server.open());
    Client client;
    int suites[2];
    setupClient(client, c.options, suites);
    pump(client, server);
    CHECK_MSG(server.status() == tls_server::Status::kFailed, c.name);
    CHECK_MSG(client.ssl.state != MBEDTLS_SSL_HANDSHAKE_OVER, c.name);
    freeClient(client);
  }

  // Garbage instead of a ClientHello.
  tls_server::Server server;
  CHECK(beginServer(server) && server.open());
  const uint8_t junk[] = {0x1e, '{', '"', 't', '"', ':', '1', '}', '\n', 0, 0, 0, 0, 0, 0, 0};
  server.receive(junk, sizeof(junk));
  CHECK(server.update() == tls_server::Status::kFailed);

  // Input beyond the buffer fails the connection instead of growing.
  tls_server::Server flooded;
  CHECK(beginServer(flooded) && flooded.open());
  std::vector<uint8_t> flood(tls_server::kInputBufferSize + 1, 0x16);
  CHECK(!flooded.receive(flood.data(), flood.size()));
  CHECK(flooded.status() == tls_server::Status::kFailed);
}

static void testTlsBeginRefusesWrongKey() {
  tls_server::Server server;
  const Bytes privateKey = fromHex(keyVector("terminal").privateHex);
  const Bytes publicKey = fromHex(keyVector("terminal").hex);
  const Bytes deviceKey = fromHex(keyVector("device").hex);
  uint8_t der[tls_certificate::kMaxDerLength];
  size_t length = 0;
  CHECK(tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, kCheckInTime,
                                testRandom, der, sizeof(der), &length));
  // Certificate of another key, or a damaged certificate: no server.
  CHECK(!server.begin(der, length, privateKey.data(), deviceKey.data(), testRandom));
  CHECK(!server.open());
  der[length / 2] ^= 1;
  CHECK(!server.begin(der, length, privateKey.data(), publicKey.data(), testRandom));
}

static void runTransportV4Tests() {
  testRecordsSplitAndCoalesce();
  testRecordsViolations();
  testRecordsFrame();
  testTlsHandshakeAndData();
  testTlsCloseNotify();
  testTlsRefusedClients();
  testTlsBeginRefusesWrongKey();
}
