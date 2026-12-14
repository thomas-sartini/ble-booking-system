// ble_session.cpp
//
// Implementation of the session state machine over TLS (see ble_session.h).

#include "ble_session.h"

#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#include "../crypto/p256.h"

namespace ble_session {
namespace {

// Rate limit (contract section 10.1): these errors count, the others do not.
bool countsForRateLimit(const char* code) {
  return strncmp(code, "TICKET_", 7) == 0 || strcmp(code, "PROOF_INVALID") == 0 ||
         strcmp(code, "BAD_MESSAGE") == 0 || strcmp(code, "NOT_AUTHENTICATED") == 0;
}

// Parses one message body: a JSON object with a string "t" (section 3.2). The records
// layer has checked UTF-8 and the length already.
bool parseMessage(const char* body, size_t length, JsonDocument* document) {
  if (deserializeJson(*document, body, length) != DeserializationError::Ok) return false;
  return document->is<JsonObject>() && (*document)["t"].is<const char*>();
}

bool hasType(JsonObjectConst message, const char* type) {
  return strcmp(message["t"].as<const char*>(), type) == 0;
}

}  // namespace

Session::~Session() {
  p256::wipe(plain_, sizeof(plain_));
  p256::wipe(body_, sizeof(body_));
  p256::wipe(record_, sizeof(record_));
  p256::wipe(cipher_, sizeof(cipher_));
}

bool Session::begin(int64_t terminalId, int64_t resourceId, tls_server::Server* tls,
                    const Hooks& hooks, RequestHandler handler) {
  ready_ = false;
  // The hooks are kept even if something else is missing, so that a terminal that cannot
  // run sessions still ends every connection.
  hooks_ = hooks;
  if (tls == nullptr || hooks.send == nullptr || hooks.disconnect == nullptr ||
      handler == nullptr) {
    return false;
  }
  terminalId_ = terminalId;
  resourceId_ = resourceId;
  tls_ = tls;
  handler_ = handler;
  ready_ = true;
  return true;
}

// ---------------------------------------------------------------------------
// Link events
// ---------------------------------------------------------------------------

void Session::onConnected(uint32_t nowMs) {
  if (tls_ != nullptr) tls_->close();
  reader_.reset();
  ++connection_;
  connectedMs_ = nowMs;
  answerRateLimited_ = false;
  enterState(State::kAwaitChannel, nowMs);
  if (!ready_) closeNow("terminal not ready (no TLS identity)");
}

void Session::onChannelOpened(uint32_t nowMs) {
  update(nowMs);
  if (state_ != State::kAwaitChannel) {
    // Only one channel per connection (section 10.1); the link refuses a second one, so
    // this means the channel came back after it closed: end the connection.
    if (state_ != State::kIdle) closeNow("unexpected L2CAP channel");
    return;
  }
  if (!tls_->open()) {
    closeNow("TLS context could not be created");
    return;
  }
  enterState(State::kTlsHandshake, nowMs);
}

void Session::onChannelData(const uint8_t* data, size_t length, uint32_t nowMs) {
  update(nowMs);  // Data after a deadline does not count.
  switch (state_) {
    case State::kTlsHandshake:
    case State::kAwaitHello:
    case State::kReady:
      if (!tls_->receive(data, length)) {
        closeNow("TLS input buffer full");
        return;
      }
      pump(nowMs);
      return;
    case State::kIdle:
    case State::kAwaitChannel:
    case State::kClosing:
      return;  // Ignored.
  }
}

void Session::onChannelClosed() {
  if (state_ != State::kIdle) closeNow("L2CAP channel closed");
}

void Session::onDisconnected() {
  if (tls_ != nullptr) tls_->close();
  reader_.reset();
  answerRateLimited_ = false;
  if (state_ != State::kIdle) {
    log("State: %s -> %s (phone disconnected)", stateName(state_), stateName(State::kIdle));
    state_ = State::kIdle;
  }
}

void Session::update(uint32_t nowMs) {
  if (state_ == State::kIdle) return;
  if (nowMs - connectedMs_ >= kConnectionTimeoutMs) {
    closeNow("connection open for 60 s");
    return;
  }
  const uint32_t inState = nowMs - stateEnteredMs_;
  switch (state_) {
    case State::kAwaitChannel:
      if (inState >= kChannelTimeoutMs) closeNow("no L2CAP channel within 10 s");
      break;
    case State::kTlsHandshake:
      if (inState >= kTlsTimeoutMs) closeNow("TLS handshake not done within 10 s");
      break;
    case State::kAwaitHello:
      if (inState >= kHelloTimeoutMs) {
        closeNow("no HELLO within 5 s");
      } else if (reader_.timedOut(nowMs)) {
        closeNow("incomplete message after 2 s");
      }
      break;
    case State::kReady:
      if (nowMs - lastActivityMs_ >= kIdleTimeoutMs) {
        closeNow("idle for 15 s");
      } else if (reader_.timedOut(nowMs)) {
        closeNow("incomplete message after 2 s");
      }
      break;
    case State::kClosing:
      if (inState >= kClosingDelayMs) closeNow("closing delay over");
      break;
    case State::kIdle:
      break;
  }
}

// ---------------------------------------------------------------------------
// TLS and records
// ---------------------------------------------------------------------------

// Drives the handshake, then reads every decrypted byte and handles each complete message.
void Session::pump(uint32_t nowMs) {
  if (state_ == State::kTlsHandshake) {
    const tls_server::Status status = tls_->update();
    if (!flush()) return;
    if (status == tls_server::Status::kFailed) {
      log("TLS handshake failed (mbedTLS error -0x%04x).",
          static_cast<unsigned>(-tls_->lastError()));
      closeNow("TLS handshake failed");
      return;
    }
    if (status != tls_server::Status::kOpen) return;
    log("TLS handshake done after %lu ms.", static_cast<unsigned long>(nowMs - stateEnteredMs_));
    enterState(State::kAwaitHello, nowMs);
  }
  while (state_ == State::kAwaitHello || state_ == State::kReady) {
    const size_t count = tls_->read(plain_, sizeof(plain_));
    if (count == 0) {
      const tls_server::Status status = tls_->status();
      if (status == tls_server::Status::kClosed) {
        closeNow("phone closed TLS");
      } else if (status == tls_server::Status::kFailed) {
        log("TLS failure (mbedTLS error -0x%04x).", static_cast<unsigned>(-tls_->lastError()));
        closeNow("TLS record could not be read");
      } else {
        flush();  // e.g. an alert or nothing
      }
      break;
    }
    size_t offset = 0;
    while (offset < count && (state_ == State::kAwaitHello || state_ == State::kReady)) {
      size_t consumed = 0;
      const json_records::Result result =
          reader_.push(plain_ + offset, count - offset, &consumed, nowMs);
      offset += consumed;
      if (result == json_records::Result::kViolation) {
        countError("BAD_MESSAGE", nowMs);
        closeNow("malformed record (section 7.3)");
      } else if (result == json_records::Result::kMessage) {
        handleMessage(nowMs);
        reader_.wipe();
      }
    }
    p256::wipe(plain_, count);
  }
}

void Session::handleMessage(uint32_t nowMs) {
  JsonDocument message;
  if (!parseMessage(reader_.body(), reader_.length(), &message)) {
    // Section 7.3: invalid JSON closes the connection without an answer.
    countError("BAD_MESSAGE", nowMs);
    closeNow("message is not a JSON object with \"t\"");
    return;
  }
  lastActivityMs_ = nowMs;
  const JsonObjectConst object = message.as<JsonObjectConst>();
  if (state_ == State::kAwaitHello) {
    handleHello(object, nowMs);
    return;
  }
  if (answerRateLimited_) {
    fail("RATE_LIMITED", nowMs);
    return;
  }
  handler_(*this, object, nowMs);
}

// Section 8.4: HELLO {t, v:4} -> HELLO_ACK {t, v:4, tid, rid}.
void Session::handleHello(JsonObjectConst hello, uint32_t nowMs) {
  if (!hasType(hello, "HELLO") || !hello["v"].is<int>()) {
    sendError("BAD_MESSAGE", nowMs);
    return;
  }
  if (hello["v"].as<int>() != kProtocolVersion) {
    sendError("UNSUPPORTED_VERSION", nowMs);
    return;
  }
  JsonDocument ack;
  ack["t"] = "HELLO_ACK";
  ack["v"] = kProtocolVersion;
  ack["tid"] = terminalId_;
  ack["rid"] = resourceId_;
  if (!sendJson(ack)) {
    closeNow("HELLO_ACK could not be sent");
    return;
  }
  answerRateLimited_ = rateLimited(nowMs);
  enterState(State::kReady, nowMs);
  if (answerRateLimited_) log("Rate limit active: the next message gets RATE_LIMITED.");
}

bool Session::send(JsonDocument& message, uint32_t nowMs) {
  (void)nowMs;
  if (state_ != State::kReady) return false;
  if (!sendJson(message)) {
    closeNow("message could not be sent");
    return false;
  }
  return true;
}

void Session::fail(const char* code, uint32_t nowMs) {
  if (state_ != State::kReady) return;
  sendError(code, nowMs);
}

// ERROR, then close_notify; the terminal disconnects after 2 s (section 9.7, 10.1).
void Session::sendError(const char* code, uint32_t nowMs) {
  countError(code, nowMs);
  JsonDocument error;
  error["t"] = "ERROR";
  error["code"] = code;
  if (!sendJson(error)) {
    closeNow("ERROR could not be sent");
    return;
  }
  log("Sent ERROR %s.", code);
  tls_->closeNotify();
  flush();
  // Nothing is decrypted or encrypted after ERROR: wipe the TLS state now.
  tls_->close();
  reader_.reset();
  if (state_ != State::kIdle) enterState(State::kClosing, nowMs);
}

// Serializes, frames, encrypts and sends one message.
bool Session::sendJson(JsonDocument& message) {
  const size_t length = measureJson(message);
  if (length == 0 || length > json_records::kMaxBodyLength) return false;
  serializeJson(message, body_, sizeof(body_));
  size_t written = 0;
  const bool ok = json_records::frame(body_, length, record_, sizeof(record_), &written) &&
                  tls_->write(record_, written) && flush();
  p256::wipe(body_, length + 1);
  p256::wipe(record_, written);
  return ok;
}

// Sends all pending ciphertext. Closes the connection and returns false if the link fails.
bool Session::flush() {
  while (tls_->pendingOutput() > 0) {
    const size_t count = tls_->takeOutput(cipher_, sizeof(cipher_));
    const bool sent = hooks_.send(cipher_, count);
    p256::wipe(cipher_, count);
    if (!sent) {
      closeNow("L2CAP send failed");
      return false;
    }
  }
  return true;
}

// ---------------------------------------------------------------------------
// Closing, rate limit and state
// ---------------------------------------------------------------------------

void Session::closeNow(const char* reason) {
  if (tls_ != nullptr) tls_->close();
  reader_.reset();
  answerRateLimited_ = false;
  if (state_ == State::kIdle) return;
  log("Disconnecting: %s.", reason);
  log("State: %s -> %s", stateName(state_), stateName(State::kIdle));
  // State first: the link may report the disconnect before disconnect() returns.
  state_ = State::kIdle;
  if (hooks_.disconnect != nullptr) hooks_.disconnect();
}

void Session::countError(const char* code, uint32_t nowMs) {
  if (!countsForRateLimit(code)) return;
  // Forget errors older than the window.
  uint8_t kept = 0;
  for (uint8_t i = 0; i < errorCount_; ++i) {
    if (nowMs - errorTimes_[i] <= kRateLimitWindowMs) errorTimes_[kept++] = errorTimes_[i];
  }
  errorCount_ = kept;
  errorTimes_[errorCount_++] = nowMs;
  if (errorCount_ >= kRateLimitErrors) {
    blocked_ = true;
    blockStartMs_ = nowMs;
    errorCount_ = 0;
    log("Rate limit: %u errors within 60 s, blocking for 60 s.",
        static_cast<unsigned>(kRateLimitErrors));
  }
}

bool Session::rateLimited(uint32_t nowMs) const {
  return blocked_ && nowMs - blockStartMs_ < kRateLimitBlockMs;
}

void Session::enterState(State next, uint32_t nowMs) {
  if (next != state_) log("State: %s -> %s", stateName(state_), stateName(next));
  state_ = next;
  stateEnteredMs_ = nowMs;
}

void Session::log(const char* format, ...) {
  if (hooks_.log == nullptr) return;
  char line[160];
  va_list args;
  va_start(args, format);
  vsnprintf(line, sizeof(line), format, args);
  va_end(args);
  hooks_.log(line);
}

const char* Session::stateName(State state) {
  switch (state) {
    case State::kIdle:         return "Idle";
    case State::kAwaitChannel: return "AwaitChannel";
    case State::kTlsHandshake: return "TlsHandshake";
    case State::kAwaitHello:   return "AwaitHello";
    case State::kReady:        return "Ready";
    case State::kClosing:      return "Closing";
  }
  return "Unknown";
}

}  // namespace ble_session
