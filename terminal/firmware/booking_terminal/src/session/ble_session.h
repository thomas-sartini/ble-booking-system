// ble_session.h
//
// Terminal side of one BLE v4 connection (docs/specs/ble/protocol.md, sections 7.3, 8 and
// 10.1): L2CAP channel -> TLS -> RFC 7464 JSON messages -> HELLO / HELLO_ACK -> requests.
//
// One Session object lives as long as the firmware runs; one BLE connection at a time is a
// session in it. The session
//   - waits for the L2CAP channel (10 s), runs the TLS handshake (10 s, tls_server.h) and
//     waits for the encrypted HELLO (5 s),
//   - answers HELLO with HELLO_ACK {v:4, tid, rid}, or ERROR UNSUPPORTED_VERSION,
//   - cuts the decrypted stream into messages (json_records.h) and hands every message after
//     HELLO to the request handler as a parsed JSON object,
//   - enforces 15 s idle and 60 s per connection, and disconnects 2 s after an ERROR,
//   - disconnects at once and without an answer on a TLS failure, a malformed record
//     (section 7.3) or invalid JSON,
//   - counts errors for the rate limit and answers RATE_LIMITED while it blocks.
// The order of the requests (AUTH_REQ, PROOF, UPDATE, SYNC) belongs to request_handler.h.
//
// The session does not use the BLE stack or the clock directly. It gets them as hooks and
// the time as a parameter, so that the host tests in tests/ can drive it with a real TLS
// client.

#pragma once

#include <ArduinoJson.h>
#include <stddef.h>
#include <stdint.h>

#include "json_records.h"
#include "tls_server.h"

namespace ble_session {

// Session limits (contract section 10.1).
constexpr uint32_t kChannelTimeoutMs = 10000;
constexpr uint32_t kTlsTimeoutMs = 10000;
constexpr uint32_t kHelloTimeoutMs = 5000;
constexpr uint32_t kIdleTimeoutMs = 15000;
constexpr uint32_t kConnectionTimeoutMs = 60000;
constexpr uint32_t kClosingDelayMs = 2000;
constexpr uint8_t kRateLimitErrors = 5;
constexpr uint32_t kRateLimitWindowMs = 60000;
constexpr uint32_t kRateLimitBlockMs = 60000;

// BLE protocol version in HELLO / HELLO_ACK (section 8.4).
constexpr int kProtocolVersion = 4;

enum class State : uint8_t {
  kIdle,          // No phone connected.
  kAwaitChannel,  // BLE connected, waiting for the L2CAP channel.
  kTlsHandshake,  // Channel open, TLS handshake running.
  kAwaitHello,    // TLS done, waiting for HELLO.
  kReady,         // HELLO_ACK sent: requests go to the request handler.
  kClosing,       // ERROR sent and close_notify queued; the terminal disconnects after 2 s.
};

struct Hooks {
  // Sends ciphertext on the L2CAP channel. Returns false if it cannot be sent.
  bool (*send)(const uint8_t* data, size_t length);
  // Ends the BLE connection. The link reports the end with onDisconnected().
  void (*disconnect)();
  // One log line, without the line end. May be nullptr.
  void (*log)(const char* line);
};

class Session;

// Called for every message after HELLO_ACK (state kReady). The handler answers with
// Session::send() or ends the session with Session::fail().
typedef void (*RequestHandler)(Session& session, JsonObjectConst request, uint32_t nowMs);

class Session {
 public:
  Session() = default;
  Session(const Session&) = delete;
  Session& operator=(const Session&) = delete;
  ~Session();

  // Sets the IDs, the TLS server (begin() already called on it) and the hooks. Returns
  // false (and refuses every connection) if an argument is missing.
  bool begin(int64_t terminalId, int64_t resourceId, tls_server::Server* tls, const Hooks& hooks,
             RequestHandler handler);

  // Link events. onDisconnected() may also be called when no session is open.
  void onConnected(uint32_t nowMs);
  void onChannelOpened(uint32_t nowMs);
  void onChannelData(const uint8_t* data, size_t length, uint32_t nowMs);
  void onChannelClosed();
  void onDisconnected();

  // Checks the time limits. Call on every loop().
  void update(uint32_t nowMs);

  // For the request handler: sends one message in kReady and keeps the session open.
  // Returns false if it could not be sent; the session is then over.
  bool send(JsonDocument& message, uint32_t nowMs);
  // For the request handler: sends ERROR with `code`, counts it for the rate limit and
  // closes the session (contract section 9.7).
  void fail(const char* code, uint32_t nowMs);
  // Number of the current connection, counted from 1. Lets the request handler drop
  // everything that belonged to an earlier connection.
  uint32_t connection() const { return connection_; }

  State state() const { return state_; }
  bool rateLimited(uint32_t nowMs) const;

  static const char* stateName(State state);

 private:
  void pump(uint32_t nowMs);
  void handleMessage(uint32_t nowMs);
  void handleHello(JsonObjectConst hello, uint32_t nowMs);
  bool sendJson(JsonDocument& message);
  bool flush();
  void sendError(const char* code, uint32_t nowMs);
  void closeNow(const char* reason);
  void countError(const char* code, uint32_t nowMs);
  void enterState(State next, uint32_t nowMs);
  void log(const char* format, ...);

  bool ready_ = false;
  int64_t terminalId_ = 0;
  int64_t resourceId_ = 0;
  tls_server::Server* tls_ = nullptr;
  Hooks hooks_ = {};
  RequestHandler handler_ = nullptr;

  State state_ = State::kIdle;
  uint32_t connection_ = 0;
  uint32_t connectedMs_ = 0;
  uint32_t stateEnteredMs_ = 0;
  uint32_t lastActivityMs_ = 0;
  // RATE_LIMITED answers the first message after HELLO_ACK of this connection.
  bool answerRateLimited_ = false;

  // Rate limit, kept across connections: times of the last counted errors.
  uint32_t errorTimes_[kRateLimitErrors] = {};
  uint8_t errorCount_ = 0;
  bool blocked_ = false;
  uint32_t blockStartMs_ = 0;

  json_records::Reader reader_;
  // Buffers, wiped after use: decrypted bytes, one outgoing message, ciphertext to send.
  uint8_t plain_[512] = {};
  char body_[json_records::kMaxBodyLength + 1] = {};
  uint8_t record_[json_records::kMaxBodyLength + 2] = {};
  uint8_t cipher_[1024] = {};
};

}  // namespace ble_session
