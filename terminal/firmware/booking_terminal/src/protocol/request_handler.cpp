// request_handler.cpp
//
// Implementation of the message order after HELLO_ACK (see request_handler.h).

#include "request_handler.h"

#include <string.h>

#include "../crypto/p256.h"

namespace request_handler {
namespace {

using ble_session::Session;
using ble_session::State;

// True if `object[field]` is the string `value`.
bool is(JsonObjectConst object, const char* field, const char* value) {
  const JsonVariantConst member = object[field];
  return member.is<const char*>() && strcmp(member.as<const char*>(), value) == 0;
}

}  // namespace

void Handler::begin(authorization::Authorization* authorization, const Hooks& hooks) {
  authorization_ = authorization;
  hooks_ = hooks;
  connection_ = 0;
  stage_ = Stage::kReady;
  updateUsed_ = false;
}

void Handler::onRequest(Session& session, JsonObjectConst request, uint32_t nowMs) {
  follow(session);
  if (authorization_ == nullptr || hooks_.checkIn == nullptr) {
    session.fail("BAD_MESSAGE", nowMs);
    return;
  }
  switch (stage_) {
    case Stage::kReady:
      handleReady(session, request, nowMs);
      return;
    case Stage::kAwaitProof:
      handleAwaitProof(session, request, nowMs);
      return;
    case Stage::kAuthorizedSync:
      handleAuthorized(session, request, nowMs);
      return;
  }
}

void Handler::update(Session& session, uint32_t nowMs) {
  follow(session);
  if (stage_ == Stage::kAwaitProof && authorization_ != nullptr &&
      authorization_->expired(nowMs)) {
    authorization_->clear();
    reject(session, "CHALLENGE_EXPIRED", nowMs);
  }
}

// Starts over when the session belongs to another connection or has not reached READY.
void Handler::follow(const Session& session) {
  const State state = session.state();
  if (session.connection() == connection_ &&
      (state == State::kReady || state == State::kClosing)) {
    return;
  }
  if (authorization_ != nullptr) authorization_->clear();
  connection_ = session.connection();
  stage_ = Stage::kReady;
  updateUsed_ = false;
}

void Handler::handleReady(Session& session, JsonObjectConst request, uint32_t nowMs) {
  if (is(request, "t", "AUTH_REQ") &&
      (is(request, "act", "CHECK_IN") || is(request, "act", "CHECK_OUT") ||
       is(request, "act", "QUERY"))) {
    handleAuthRequest(session, request, nowMs);
  } else if (is(request, "t", "UPDATE") && !updateUsed_) {
    updateUsed_ = true;
    handleUpdate(session, request, nowMs);
  } else if (is(request, "t", "SYNC")) {
    session.fail("NOT_AUTHENTICATED", nowMs);
  } else {
    // PROOF needs a CHALLENGE.
    session.fail("BAD_MESSAGE", nowMs);
  }
}

void Handler::handleAwaitProof(Session& session, JsonObjectConst request, uint32_t nowMs) {
  if (is(request, "t", "PROOF")) {
    handleProof(session, request, nowMs);
    return;
  }
  authorization_->clear();
  reject(session, is(request, "t", "SYNC") ? "NOT_AUTHENTICATED" : "BAD_MESSAGE", nowMs);
}

void Handler::handleAuthorized(Session& session, JsonObjectConst request, uint32_t nowMs) {
  if (is(request, "t", "SYNC")) {
    handleSync(session, nowMs);
  } else if (is(request, "t", "UPDATE")) {
    handleUpdate(session, request, nowMs);
  } else {
    session.fail("BAD_MESSAGE", nowMs);
  }
}

void Handler::handleAuthRequest(Session& session, JsonObjectConst request, uint32_t nowMs) {
  char challenge[authorization::kChallengeText + 1];
  if (const char* error = authorization_->request(request, nowMs, challenge)) {
    reject(session, error, nowMs);
    return;
  }
  JsonDocument message;
  message["t"] = "CHALLENGE";
  message["c"] = challenge;
  if (session.send(message, nowMs)) {
    stage_ = Stage::kAwaitProof;
  } else {
    authorization_->clear();
  }
  p256::wipe(challenge, sizeof(challenge));
}

void Handler::handleProof(Session& session, JsonObjectConst request, uint32_t nowMs) {
  if (const char* error = authorization_->proof(request, nowMs)) {
    reject(session, error, nowMs);
    return;
  }
  JsonDocument result;
  const char* error = execute(&result);
  authorization_->clear();
  if (error != nullptr && strcmp(error, "STORAGE_FULL") == 0) {
    // Section 9.7: after a valid proof, STORAGE_FULL keeps the session open for SYNC.
    JsonDocument answer;
    answer["t"] = "ERROR";
    answer["code"] = error;
    if (session.send(answer, nowMs)) stage_ = Stage::kAuthorizedSync;
    return;
  }
  if (error != nullptr) {
    // The execution has given the feedback already.
    session.fail(error, nowMs);
    return;
  }
  // Section 9.5: only the receipt of this operation; an AUTO_END goes out by SYNC.
  JsonDocument answer;
  answer["t"] = "RESULT";
  answer["receipt"] = result["receipt"];
  if (session.send(answer, nowMs)) stage_ = Stage::kAuthorizedSync;
}

// Runs the request that the PROOF has just authenticated.
const char* Handler::execute(JsonDocument* result) {
  switch (authorization_->action()) {
    case authorization::Action::kCheckIn:
      return hooks_.checkIn(authorization_->checkIn(), result);
    case authorization::Action::kCheckOut:
      return hooks_.checkOut != nullptr ? hooks_.checkOut(authorization_->checkOut(), result)
                                        : "STORAGE_ERROR";
    case authorization::Action::kQuery:
      return hooks_.query != nullptr ? hooks_.query(authorization_->query(), result)
                                     : "STORAGE_ERROR";
    case authorization::Action::kNone:
      break;
  }
  return "STORAGE_ERROR";
}

void Handler::handleUpdate(Session& session, JsonObjectConst request, uint32_t nowMs) {
  if (!request["update"].is<const char*>()) {
    session.fail("BAD_MESSAGE", nowMs);
    return;
  }
  JsonDocument answer;
  answer["t"] = "UPDATE_RESULT";
  answer["status"] = hooks_.applyUpdate != nullptr &&
      hooks_.applyUpdate(request["update"].as<const char*>()) ? "APPLIED" : "IGNORED";
  session.send(answer, nowMs);
}

void Handler::handleSync(Session& session, uint32_t nowMs) {
  JsonDocument answer;
  if (hooks_.sync == nullptr || !hooks_.sync(&answer)) {
    session.fail("STORAGE_ERROR", nowMs);
    return;
  }
  session.send(answer, nowMs);
}

void Handler::reject(Session& session, const char* code, uint32_t nowMs) {
  if (hooks_.rejected != nullptr) hooks_.rejected(code);
  session.fail(code, nowMs);
}

}  // namespace request_handler
