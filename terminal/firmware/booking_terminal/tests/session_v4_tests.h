// session_v4_tests.h
//
// Tests for the BLE v4 session (ble_session.h) and the request order (request_handler.h).
// A real mbedTLS client plays the app over an in-memory L2CAP channel: it runs the TLS 1.2
// handshake, pins the terminal key and exchanges RFC 7464 JSON messages. Checked: the state
// machine and time limits of section 10.1, HELLO / HELLO_ACK of section 8.4, the close rules
// of section 7.3, the rate limit, and AUTH_REQ -> CHALLENGE -> PROOF -> RESULT for CHECK_IN,
// CHECK_OUT and QUERY, followed by SYNC, with the ledger on an in-memory store. Included by
// host_tests.cpp after transport_v4_tests.h.

#pragma once

#include <string>
#include <vector>

#include "../src/protocol/request_handler.h"
#include "../src/session/ble_session.h"

using ble_session::Session;
using ble_session::State;

namespace v4 {

// The terminal side of the link.
std::vector<uint8_t> toPhone;
bool disconnected = false;
bool sendWorks = true;

bool send(const uint8_t* data, size_t length) {
  if (!sendWorks) return false;
  toPhone.insert(toPhone.end(), data, data + length);
  return true;
}
void disconnect() { disconnected = true; }
const ble_session::Hooks kHooks = {send, disconnect, nullptr};  // send, disconnect, log

// A request handler for the session tests: {"t":"FAIL","code":X} -> fail(X), anything else
// -> {"t":"ECHO","got":<t>}.
std::vector<std::string> handled;
void echo(Session& session, JsonObjectConst request, uint32_t nowMs) {
  handled.push_back(request["t"].as<std::string>());
  if (request["t"] == "FAIL") {
    session.fail(request["code"].as<const char*>(), nowMs);
    return;
  }
  JsonDocument answer;
  answer["t"] = "ECHO";
  answer["got"] = request["t"];
  session.send(answer, nowMs);
}

tls_server::Server server;

void reset() {
  toPhone.clear();
  disconnected = false;
  sendWorks = true;
  handled.clear();
}

bool begin(Session& s, ble_session::RequestHandler handler = echo) {
  reset();
  return tls_harness::beginServer(server) &&
         s.begin(kVectorTid, kVectorRid, &server, kHooks, handler);
}

// The app: a TLS client and what it has received.
struct Phone {
  tls_harness::Client client;
  int suites[2];
  bool closed = false;  // close_notify received
  explicit Phone(const tls_harness::ClientOptions& options = tls_harness::ClientOptions()) {
    tls_harness::setupClient(client, options, suites);
  }
  ~Phone() { tls_harness::freeClient(client); }
};

// Moves bytes both ways until nothing moves; the phone's bytes in pieces of `chunk`.
void shuttle(Session& s, Phone& p, uint32_t nowMs, size_t chunk = 4096) {
  for (int round = 0; round < 400; ++round) {
    bool progress = false;
    if (p.client.ssl.state != MBEDTLS_SSL_HANDSHAKE_OVER) mbedtls_ssl_handshake_step(&p.client.ssl);
    while (!p.client.outbox.empty() && !disconnected) {
      const size_t count = std::min(chunk, p.client.outbox.size());
      const std::vector<uint8_t> piece(p.client.outbox.begin(), p.client.outbox.begin() + count);
      p.client.outbox.erase(p.client.outbox.begin(), p.client.outbox.begin() + count);
      s.onChannelData(piece.data(), piece.size(), nowMs);
      progress = true;
    }
    if (!toPhone.empty()) {
      p.client.inbox.insert(p.client.inbox.end(), toPhone.begin(), toPhone.end());
      toPhone.clear();
      progress = true;
    }
    if (!progress && (p.client.ssl.state == MBEDTLS_SSL_HANDSHAKE_OVER || disconnected)) return;
  }
}

// BLE connection, L2CAP channel and TLS handshake.
void open(Session& s, Phone& p, uint32_t nowMs, size_t chunk = 4096) {
  disconnected = false;
  s.onConnected(nowMs);
  s.onChannelOpened(nowMs);
  shuttle(s, p, nowMs, chunk);
}

// Sends raw plaintext bytes inside TLS.
void sendRaw(Session& s, Phone& p, const std::string& bytes, uint32_t nowMs) {
  mbedtls_ssl_write(&p.client.ssl, reinterpret_cast<const unsigned char*>(bytes.data()),
                    bytes.size());
  shuttle(s, p, nowMs);
}

std::string record(const std::string& body) { return "\x1e" + body + "\n"; }

// All complete messages the phone has received since the last call.
std::vector<std::string> receive(Phone& p) {
  std::string stream;
  for (;;) {
    unsigned char buffer[1024];
    const int result = mbedtls_ssl_read(&p.client.ssl, buffer, sizeof(buffer));
    if (result > 0) {
      stream.append(reinterpret_cast<char*>(buffer), result);
      continue;
    }
    if (result == MBEDTLS_ERR_SSL_PEER_CLOSE_NOTIFY) p.closed = true;
    break;
  }
  std::vector<std::string> messages;
  size_t position = 0;
  while (position < stream.size()) {
    const size_t end = stream.find('\n', position);
    if (stream[position] != '\x1e' || end == std::string::npos) {
      messages.push_back("<malformed>");
      break;
    }
    messages.push_back(stream.substr(position + 1, end - position - 1));
    position = end + 1;
  }
  return messages;
}

// Sends one message and returns the last answer, or "" if there is none.
std::string exchange(Session& s, Phone& p, const std::string& json, uint32_t nowMs) {
  sendRaw(s, p, record(json), nowMs);
  const std::vector<std::string> answers = receive(p);
  return answers.empty() ? "" : answers.back();
}

std::string helloAck() {
  return "{\"t\":\"HELLO_ACK\",\"v\":4,\"tid\":" + std::to_string(kVectorTid) +
         ",\"rid\":" + std::to_string(kVectorRid) + "}";
}

// Connection up to READY.
bool ready(Session& s, Phone& p, uint32_t nowMs) {
  open(s, p, nowMs);
  return exchange(s, p, "{\"t\":\"HELLO\",\"v\":4}", nowMs) == helloAck() &&
         s.state() == State::kReady;
}

std::string error(const char* code) { return std::string("{\"t\":\"ERROR\",\"code\":\"") + code + "\"}"; }

// The link reports the end of the connection the session asked for.
void linkDown(Session& s) {
  s.onDisconnected();
  disconnected = false;
}

}  // namespace v4

static void testSessionV4Handshake() {
  using namespace v4;
  Session unready;
  CHECK(!unready.begin(1, 2, nullptr, kHooks, echo));
  reset();
  unready.onConnected(0);
  CHECK(disconnected && unready.state() == State::kIdle);

  Session s;
  CHECK(begin(s));
  CHECK(s.state() == State::kIdle);
  s.onConnected(1000);
  CHECK(s.state() == State::kAwaitChannel && s.connection() == 1);
  // Bytes before the channel are ignored.
  const uint8_t junk[] = {0x16, 0x03, 0x01};
  s.onChannelData(junk, sizeof(junk), 1000);
  CHECK(s.state() == State::kAwaitChannel && toPhone.empty());
  s.onChannelOpened(1000);
  CHECK(s.state() == State::kTlsHandshake);

  // The handshake with the phone's bytes in pieces of 5 bytes.
  Phone p;
  shuttle(s, p, 1100, 5);
  CHECK(p.client.ssl.state == MBEDTLS_SSL_HANDSHAKE_OVER);
  CHECK(s.state() == State::kAwaitHello);
  CHECK(std::string(mbedtls_ssl_get_version(&p.client.ssl)) == "TLSv1.2");
  CHECK(tls_harness::peerKeyMatches(p.client, "terminal"));

  // HELLO split over two TLS records and two reads.
  sendRaw(s, p, "\x1e{\"t\":\"HEL", 1200);
  CHECK(receive(p).empty() && s.state() == State::kAwaitHello);
  sendRaw(s, p, "LO\",\"v\":4}\n", 1300);
  const std::vector<std::string> ack = receive(p);
  CHECK(ack.size() == 1 && ack[0] == helloAck());
  CHECK(s.state() == State::kReady);

  // Two messages in one record: two answers, in order.
  sendRaw(s, p, record("{\"t\":\"A\"}") + record("{\"t\":\"B\",\"x\":[1,2]}"), 1400);
  const std::vector<std::string> answers = receive(p);
  CHECK(answers.size() == 2 && answers[0] == "{\"t\":\"ECHO\",\"got\":\"A\"}" &&
        answers[1] == "{\"t\":\"ECHO\",\"got\":\"B\"}");
  // A message of exactly 2048 bytes is fine.
  const std::string big = "{\"t\":\"C\",\"p\":\"" + std::string(2048 - 16, 'x') + "\"}";
  CHECK(big.size() == 2048);
  CHECK(exchange(s, p, big, 1500) == "{\"t\":\"ECHO\",\"got\":\"C\"}");

  // The phone closes TLS: the terminal disconnects.
  mbedtls_ssl_close_notify(&p.client.ssl);
  shuttle(s, p, 1600);
  CHECK(disconnected && s.state() == State::kIdle);
  linkDown(s);

  // A new connection needs a new full handshake.
  Phone second;
  CHECK(ready(s, second, 5000) && s.connection() == 2);
}

static void testSessionV4HelloErrors() {
  using namespace v4;
  Session s;
  CHECK(begin(s));
  struct Case {
    const char* name;
    std::string bytes;
    std::string answer;  // "" = disconnect without an answer
  };
  const std::vector<Case> cases = {
      {"other version", record("{\"t\":\"HELLO\",\"v\":1}"), error("UNSUPPORTED_VERSION")},
      {"version as text", record("{\"t\":\"HELLO\",\"v\":\"4\"}"), error("BAD_MESSAGE")},
      {"no version", record("{\"t\":\"HELLO\"}"), error("BAD_MESSAGE")},
      {"request before HELLO", record("{\"t\":\"SYNC\"}"), error("BAD_MESSAGE")},
      {"not JSON", record("HELLO"), ""},
      {"array", record("[1,2]"), ""},
      {"no t", record("{\"v\":4}"), ""},
      {"no record separator", "{\"t\":\"HELLO\",\"v\":4}\n", ""},
      {"CR LF", "\x1e{\"t\":\"HELLO\",\"v\":4}\r\n", ""},
      {"invalid UTF-8", record("{\"t\":\"HELLO\",\"v\":4,\"x\":\"\xff\"}"), ""},
      {"too long", record("{\"t\":\"HELLO\",\"x\":\"" + std::string(2048, 'a') + "\"}"), ""},
  };
  uint32_t t = 1000;
  for (const Case& c : cases) {
    Phone p;
    open(s, p, t);
    CHECK_MSG(s.state() == State::kAwaitHello, c.name);
    sendRaw(s, p, c.bytes, t + 10);
    const std::vector<std::string> answers = receive(p);
    if (c.answer.empty()) {
      CHECK_MSG(answers.empty() && disconnected && s.state() == State::kIdle, c.name);
    } else {
      CHECK_MSG(answers.size() == 1 && answers[0] == c.answer, c.name);
      // ERROR is followed by close_notify; the terminal disconnects after 2 s.
      CHECK_MSG(p.closed && s.state() == State::kClosing && !disconnected, c.name);
      s.update(t + 10 + 1999);
      CHECK(!disconnected);
      s.update(t + 10 + 2000);
      CHECK_MSG(disconnected && s.state() == State::kIdle, c.name);
    }
    CHECK_MSG(handled.empty(), c.name);
    linkDown(s);
    t += 200000;  // past the rate limit window
  }

  // A message must be complete 2 s after its separator.
  Phone p;
  open(s, p, t);
  sendRaw(s, p, "\x1e{\"t\":\"HEL", t);
  s.update(t + 1999);
  CHECK(!disconnected);
  s.update(t + 2000);
  CHECK(disconnected && s.state() == State::kIdle);
}

static void testSessionV4Timeouts() {
  using namespace v4;
  Session s;
  CHECK(begin(s));
  // No channel within 10 s.
  s.onConnected(1000);
  s.update(1000 + 9999);
  CHECK(!disconnected);
  s.update(1000 + 10000);
  CHECK(disconnected && s.state() == State::kIdle);
  linkDown(s);
  // No TLS within 10 s of the channel.
  s.onConnected(20000);
  s.onChannelOpened(25000);
  s.update(25000 + 9999);
  CHECK(!disconnected && s.state() == State::kTlsHandshake);
  s.update(25000 + 10000);
  CHECK(disconnected);
  linkDown(s);
  {
    // No HELLO within 5 s of the handshake.
    Phone p;
    open(s, p, 50000);
    CHECK(s.state() == State::kAwaitHello);
    s.update(50000 + 4999);
    CHECK(!disconnected);
    s.update(50000 + 5000);
    CHECK(disconnected);
    linkDown(s);
  }
  {
    // 15 s idle in READY; a message restarts the idle time.
    Phone p;
    CHECK(ready(s, p, 100000));
    CHECK(exchange(s, p, "{\"t\":\"A\"}", 110000) == "{\"t\":\"ECHO\",\"got\":\"A\"}");
    s.update(110000 + 14999);
    CHECK(!disconnected);
    s.update(110000 + 15000);
    CHECK(disconnected);
    linkDown(s);
  }
  {
    // 60 s per connection, even with traffic.
    Phone p;
    CHECK(ready(s, p, 200000));
    for (uint32_t t = 210000; t < 260000; t += 10000) {
      CHECK(exchange(s, p, "{\"t\":\"A\"}", t) == "{\"t\":\"ECHO\",\"got\":\"A\"}");
    }
    s.update(200000 + 59999);
    CHECK(!disconnected);
    s.update(200000 + 60000);
    CHECK(disconnected);
    linkDown(s);
  }
  {
    // A message after a deadline does not count.
    Phone p;
    CHECK(ready(s, p, 300000));
    const size_t before = handled.size();
    CHECK(exchange(s, p, "{\"t\":\"A\"}", 300000 + 15000) == "");
    CHECK(disconnected && handled.size() == before);
    linkDown(s);
  }
}

static void testSessionV4Failures() {
  using namespace v4;
  Session s;
  CHECK(begin(s));
  {
    // Garbage instead of a ClientHello: disconnect, no application answer.
    s.onConnected(1000);
    s.onChannelOpened(1000);
    const std::string garbage = record("{\"t\":\"HELLO\",\"v\":4}") + std::string(16, '\0');
    s.onChannelData(reinterpret_cast<const uint8_t*>(garbage.data()), garbage.size(), 1010);
    CHECK(disconnected && s.state() == State::kIdle);
    linkDown(s);
  }
  {
    // A client without Extended Master Secret is refused.
    tls_harness::ClientOptions options;
    options.extendedMasterSecret = false;
    Phone p(options);
    open(s, p, 2000);
    CHECK(disconnected && p.client.ssl.state != MBEDTLS_SSL_HANDSHAKE_OVER);
    linkDown(s);
  }
  {
    // A changed ciphertext byte in READY: disconnect without an answer.
    Phone p;
    CHECK(ready(s, p, 3000));
    const std::string message = record("{\"t\":\"A\"}");
    mbedtls_ssl_write(&p.client.ssl, reinterpret_cast<const unsigned char*>(message.data()),
                      message.size());
    p.client.outbox[p.client.outbox.size() - 2] ^= 0x01;
    shuttle(s, p, 3010);
    CHECK(disconnected && receive(p).empty() && handled.empty());
    linkDown(s);
  }
  {
    // The channel closes, or a second channel opens: disconnect.
    Phone p;
    CHECK(ready(s, p, 4000));
    s.onChannelClosed();
    CHECK(disconnected && s.state() == State::kIdle);
    linkDown(s);
    Phone q;
    CHECK(ready(s, q, 5000));
    s.onChannelOpened(5010);
    CHECK(disconnected);
    linkDown(s);
  }
  {
    // The link cannot send: disconnect.
    Phone p;
    open(s, p, 6000);
    sendWorks = false;
    sendRaw(s, p, record("{\"t\":\"HELLO\",\"v\":4}"), 6010);
    CHECK(disconnected && s.state() == State::kIdle);
    sendWorks = true;
    linkDown(s);
  }
}

static void testSessionV4RateLimit() {
  using namespace v4;
  Session s;
  CHECK(begin(s));
  // Errors that count: TICKET_*, PROOF_INVALID, BAD_MESSAGE, NOT_AUTHENTICATED. Others not.
  const char* const codes[] = {"DOOR_OPEN", "TICKET_EXPIRED", "PROOF_INVALID", "BAD_MESSAGE",
                               "OP_CONFLICT", "NOT_AUTHENTICATED"};
  uint32_t t = 1000;
  for (const char* code : codes) {
    Phone p;
    CHECK(ready(s, p, t));
    CHECK(exchange(s, p, std::string("{\"t\":\"FAIL\",\"code\":\"") + code + "\"}", t + 10) ==
          error(code));
    s.update(t + 3000);
    linkDown(s);
    t += 5000;
  }
  CHECK(!s.rateLimited(t));
  {
    Phone p;
    CHECK(ready(s, p, t));
    CHECK(exchange(s, p, "{\"t\":\"FAIL\",\"code\":\"TICKET_INVALID\"}", t) == error("TICKET_INVALID"));
    s.update(t + 3000);
    linkDown(s);
  }
  // Fifth counted error within 60 s: blocked. HELLO still gets HELLO_ACK, the next message
  // RATE_LIMITED, and the handler sees nothing.
  CHECK(s.rateLimited(t));
  {
    Phone p;
    CHECK(ready(s, p, t + 10000));
    const size_t before = handled.size();
    CHECK(exchange(s, p, "{\"t\":\"A\"}", t + 10010) == error("RATE_LIMITED"));
    CHECK(handled.size() == before && s.state() == State::kClosing);
    s.update(t + 13000);
    linkDown(s);
  }
  // RATE_LIMITED itself does not extend the block.
  CHECK(s.rateLimited(t + 59999) && !s.rateLimited(t + 60000));
  {
    Phone p;
    CHECK(ready(s, p, t + 60000));
    CHECK(exchange(s, p, "{\"t\":\"A\"}", t + 60010) == "{\"t\":\"ECHO\",\"got\":\"A\"}");
  }
}

// ---------------------------------------------------------------------------
// Request order with the ledger on an in-memory store
// ---------------------------------------------------------------------------

namespace flow {

ledger::Ledger* records = nullptr;
authorization::Authorization authorizer;
request_handler::Handler handler;
std::vector<std::string> rejections;
int executions = 0;
const char* forced = nullptr;  // if set, a CHECK_IN returns this error instead of committing
// The clock of the fake terminal: TRUSTED, door closed, nothing acknowledged.
int64_t now = kCheckInTime;

ledger::Conditions conditions() { return ledger::Conditions{now, true, true, 0}; }

bool clock(int64_t* time, bool* isTrusted) {
  *time = now;
  *isTrusted = true;
  return true;
}
bool knownOperation(const char* op) { return records->findOperation(op, nullptr); }
const char* preflightCheckIn(const ledger::CheckIn& checkIn) {
  return records->preflightCheckIn(checkIn);
}
const char* preflightCheckOut(ledger::CheckOut* checkOut) {
  return records->preflightCheckOut(checkOut);
}
const char* preflightQuery(ledger::Query* query) { return records->preflightQuery(query); }

const char* checkIn(const ledger::CheckIn& checkIn, JsonDocument* result) {
  ++executions;
  if (forced != nullptr) return forced;
  bool created = false;
  return records->commitCheckIn(checkIn, conditions(), result, &created);
}
const char* checkOut(const ledger::CheckOut& checkOut, JsonDocument* result) {
  ++executions;
  bool created = false;
  return records->commitCheckOut(checkOut, conditions(), result, &created);
}
const char* query(const ledger::Query& query, JsonDocument* result) {
  return records->queryResult(query.op, result) ? nullptr : "STORAGE_ERROR";
}
bool sync(JsonDocument* reply) { return records->pendingReceipts(0, reply); }
void rejected(const char* code) { rejections.push_back(code); }

void onRequest(Session& current, JsonObjectConst request, uint32_t nowMs) {
  handler.onRequest(current, request, nowMs);
}

bool begin(Session& s, ledger_harness::MemoryStore& memory, ledger::Ledger& l) {
  auth_harness::reset();
  records = &l;
  l.begin(&memory, ledger_harness::identity());
  rejections.clear();
  executions = 0;
  forced = nullptr;
  now = kCheckInTime;
  auth_harness::keys[0] = backendKey(kBackendKid, "backend");
  const authorization::Terminal terminal = {kVectorTid, kVectorRid, auth_harness::keys, 1};
  authorization::Hooks hooks = {};
  hooks.clock = clock;
  hooks.random = auth_harness::challengeRandom;
  hooks.knownOperation = knownOperation;
  hooks.preflightCheckIn = preflightCheckIn;
  hooks.preflightCheckOut = preflightCheckOut;
  hooks.preflightQuery = preflightQuery;
  authorizer.begin(terminal, hooks);
  // UPDATE is not wired: every UPDATE is answered IGNORED.
  request_handler::Hooks requestHooks = {};
  requestHooks.checkIn = checkIn;
  requestHooks.checkOut = checkOut;
  requestHooks.query = query;
  requestHooks.rejected = rejected;
  requestHooks.sync = sync;
  handler.begin(&authorizer, requestHooks);
  return v4::begin(s, onRequest);
}

// One message and the answer; runs the handler's timer like loop() does.
std::string talk(Session& s, v4::Phone& p, const std::string& json, uint32_t nowMs) {
  const std::string answer = v4::exchange(s, p, json, nowMs);
  handler.update(s, nowMs);
  return answer;
}

std::string challengeMessage(const char* challenge) {
  return std::string("{\"t\":\"CHALLENGE\",\"c\":\"") + challenge + "\"}";
}
std::string resultMessage(const char* receipt) {
  return std::string("{\"t\":\"RESULT\",\"receipt\":") + receipt + "}";
}
std::string syncResult(const std::string& receipts) {
  return "{\"t\":\"SYNC_RESULT\",\"receipts\":[" + receipts + "]}";
}

const std::string kChallenge = challengeMessage(kChallengeB64u);
const std::string kIgnored = "{\"t\":\"UPDATE_RESULT\",\"status\":\"IGNORED\"}";

}  // namespace flow

static void testRequestFlowCheckIn() {
  using namespace flow;
  Session s;
  ledger_harness::MemoryStore memory;
  ledger::Ledger l;
  CHECK(begin(s, memory, l));
  const std::string authReq = kCheckInAuthReq;
  {
    v4::Phone p;
    CHECK(v4::ready(s, p, 1000));
    // An UPDATE before the proof is answered.
    CHECK(talk(s, p, "{\"t\":\"UPDATE\",\"update\":\"x.y.z\"}", 1500) == kIgnored);
    CHECK(talk(s, p, authReq, 2000) == kChallenge);
    CHECK(s.state() == State::kReady && authorizer.pending());
    // RESULT carries only the receipt (section 9.5) and the session stays open for SYNC.
    const std::string result = talk(s, p, auth_harness::checkInProof(), 3000);
    CHECK(result == kCheckInResult);
    CHECK(s.state() == State::kReady && handler.authorized());
    CHECK(executions == 1 && rejections.empty() && l.lastEvent() == 1 && l.loan().active);
    // AUTHORIZED_SYNC: UPDATE and SYNC are answered, a second AUTH_REQ is BAD_MESSAGE.
    CHECK(talk(s, p, "{\"t\":\"UPDATE\",\"update\":\"x.y.z\"}", 3500) == kIgnored);
    CHECK(talk(s, p, "{\"t\":\"SYNC\"}", 3600) == syncResult(kReceiptJson));
    CHECK(talk(s, p, authReq, 4000) == v4::error("BAD_MESSAGE"));
    CHECK(s.state() == State::kClosing && executions == 1);
    s.update(6000);
    v4::linkDown(s);
  }
  {
    // A retry of the same op on a new connection returns the saved receipt.
    v4::Phone p;
    CHECK(v4::ready(s, p, 10000));
    CHECK(talk(s, p, authReq, 10100) == kChallenge);
    CHECK(talk(s, p, auth_harness::checkInProof(), 10200) == kCheckInResult);
    CHECK(executions == 2 && l.lastEvent() == 1);
    CHECK(talk(s, p, "{\"t\":\"SYNC\"}", 10300) == syncResult(kReceiptJson));
    s.update(100000);
    v4::linkDown(s);
  }
  {
    // QUERY of the same op: the saved receipt again, signed with act QUERY.
    v4::Phone p;
    CHECK(v4::ready(s, p, 200000));
    CHECK(talk(s, p, auth_harness::queryReq(), 200100) == kChallenge);
    CHECK(talk(s, p, auth_harness::proofMessage(auth_harness::querySig().c_str()), 200200) ==
          kCheckInResult);
    CHECK(executions == 2 && l.lastEvent() == 1 && handler.authorized());
    s.update(300000);
    v4::linkDown(s);
  }
  {
    // CHECK_OUT of the vector file ends the loan; SYNC then returns both receipts.
    v4::Phone p;
    now = kCheckOutTime;
    auth_harness::challengeText = kCheckOutChallengeB64u;
    CHECK(v4::ready(s, p, 400000));
    CHECK(talk(s, p, auth_harness::checkOutReq(), 400100) ==
          challengeMessage(kCheckOutChallengeB64u));
    CHECK(talk(s, p, auth_harness::proofMessage(auth_harness::checkOutSig().c_str(), kCheckOutOp),
               400200) == resultMessage(kCheckOutReceiptJson));
    CHECK(executions == 3 && l.lastEvent() == 2 && !l.loan().active);
    CHECK(talk(s, p, "{\"t\":\"SYNC\"}", 400300) ==
          syncResult(std::string(kReceiptJson) + "," + kCheckOutReceiptJson));
  }
}

static void testRequestFlowErrors() {
  using namespace flow;
  Session s;
  ledger_harness::MemoryStore memory;
  ledger::Ledger l;
  CHECK(begin(s, memory, l));
  const std::string authReq = kCheckInAuthReq;
  uint32_t t = 1000;
  // Runs `steps` (message, expected answer) on a new connection.
  const auto run = [&](const std::vector<std::pair<std::string, std::string>>& steps) {
    v4::Phone p;
    CHECK(v4::ready(s, p, t));
    for (const auto& step : steps) {
      CHECK_MSG(talk(s, p, step.first, t + 10) == step.second, step.first.c_str());
    }
    s.update(t + 100000);
    v4::linkDown(s);
    t += 200000;  // past the rate limit window
  };

  // READY: SYNC before the proof, PROOF without CHALLENGE, a second UPDATE, an UPDATE
  // without a token. No rejection signal.
  run({{"{\"t\":\"SYNC\"}", v4::error("NOT_AUTHENTICATED")}});
  run({{auth_harness::checkInProof(), v4::error("BAD_MESSAGE")}});
  run({{"{\"t\":\"UPDATE\",\"update\":\"a\"}", kIgnored},
       {"{\"t\":\"UPDATE\",\"update\":\"a\"}", v4::error("BAD_MESSAGE")}});
  run({{"{\"t\":\"UPDATE\"}", v4::error("BAD_MESSAGE")}});
  CHECK(rejections.empty() && executions == 0);

  // Refused by the records before the CHALLENGE: ERROR and a rejection signal.
  run({{auth_harness::checkOutReq(), v4::error("NO_ACTIVE_LOAN")}});
  run({{auth_harness::queryReq(), v4::error("NOT_FOUND")}});
  CHECK(rejections.size() == 2 && rejections[0] == "NO_ACTIVE_LOAN" &&
        rejections[1] == "NOT_FOUND");

  // A wrong ticket: ERROR and a rejection signal.
  run({{auth_harness::authReq(kBadTicketJws[0].jws), v4::error("TICKET_INVALID")}});
  CHECK(rejections.size() == 3 && rejections[2] == "TICKET_INVALID");

  // After the CHALLENGE: something else than PROOF, or SYNC.
  run({{authReq, kChallenge}, {authReq, v4::error("BAD_MESSAGE")}});
  run({{authReq, kChallenge}, {"{\"t\":\"SYNC\"}", v4::error("NOT_AUTHENTICATED")}});
  CHECK(rejections.size() == 5 && rejections[4] == "NOT_AUTHENTICATED");
  CHECK(!authorizer.pending() && executions == 0);

  // An invalid PROOF (another channel binding): PROOF_INVALID, nothing executed.
  run({{authReq, kChallenge},
       {auth_harness::proofMessage(auth_harness::checkInSig("device", "AAAA").c_str()),
        v4::error("PROOF_INVALID")}});
  CHECK(executions == 0 && rejections.back() == "PROOF_INVALID");

  {
    // No PROOF within 10 s.
    v4::Phone p;
    CHECK(v4::ready(s, p, t));
    CHECK(talk(s, p, authReq, t + 10) == kChallenge);
    handler.update(s, t + 10 + 9999);
    v4::shuttle(s, p, t + 10 + 9999);
    CHECK(s.state() == State::kReady && v4::receive(p).empty());
    handler.update(s, t + 10 + 10000);
    v4::shuttle(s, p, t + 10 + 10000);
    const std::vector<std::string> answers = v4::receive(p);
    CHECK(answers.size() == 1 && answers[0] == v4::error("CHALLENGE_EXPIRED"));
    CHECK(s.state() == State::kClosing && rejections.back() == "CHALLENGE_EXPIRED");
    s.update(t + 100000);
    v4::linkDown(s);
    t += 200000;
  }
  {
    // The challenge does not survive the connection.
    v4::Phone p;
    CHECK(v4::ready(s, p, t));
    CHECK(talk(s, p, authReq, t + 10) == kChallenge);
    s.onDisconnected();
    handler.update(s, t + 20);
    CHECK(!authorizer.pending());
    v4::Phone q;
    CHECK(v4::ready(s, q, t + 30));
    CHECK(talk(s, q, auth_harness::checkInProof(), t + 40) == v4::error("BAD_MESSAGE"));
    CHECK(executions == 0 && l.lastEvent() == 0);
    s.update(t + 100000);
    v4::linkDown(s);
    t += 200000;
  }

  // STORAGE_FULL after a valid proof keeps the session open for SYNC (section 9.7).
  forced = "STORAGE_FULL";
  {
    v4::Phone p;
    CHECK(v4::ready(s, p, t));
    CHECK(talk(s, p, authReq, t + 10) == kChallenge);
    CHECK(talk(s, p, auth_harness::checkInProof(), t + 20) == v4::error("STORAGE_FULL"));
    CHECK(s.state() == State::kReady && handler.authorized());
    CHECK(talk(s, p, "{\"t\":\"UPDATE\",\"update\":\"a\"}", t + 30) == kIgnored);
    CHECK(talk(s, p, "{\"t\":\"SYNC\"}", t + 40) == syncResult(""));
    s.update(t + 100000);
    v4::linkDown(s);
    t += 200000;
  }
  forced = nullptr;

  // The write fails after a valid PROOF: STORAGE_ERROR, nothing recorded, session ends.
  memory.writesLeft = 0;
  run({{authReq, kChallenge}, {auth_harness::checkInProof(), v4::error("STORAGE_ERROR")}});
  CHECK(l.lastEvent() == 0 && !l.loan().active);
  memory.writesLeft = -1;
}

static void runSessionV4Tests() {
  testSessionV4Handshake();
  testSessionV4HelloErrors();
  testSessionV4Timeouts();
  testSessionV4Failures();
  testSessionV4RateLimit();
  testRequestFlowCheckIn();
  testRequestFlowErrors();
}
