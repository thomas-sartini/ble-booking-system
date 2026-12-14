// request_handler.h
//
// The order of the messages after HELLO_ACK (docs/specs/ble/protocol.md, sections 9.1 and
// 10.1). The session (ble_session.h) is in its state kReady; this handler keeps the protocol
// states inside it:
//
//   READY            UPDATE (once) -> UPDATE_RESULT, stay
//                    AUTH_REQ CHECK_IN/CHECK_OUT/QUERY: checks ok -> CHALLENGE,
//                    AWAIT_PROOF; else ERROR
//                    SYNC -> NOT_AUTHENTICATED; anything else -> BAD_MESSAGE
//   AWAIT_PROOF      PROOF: valid -> execute -> RESULT, AUTHORIZED_SYNC
//                                     or ERROR STORAGE_FULL, AUTHORIZED_SYNC
//                                     or another ERROR
//                    10 s without PROOF -> CHALLENGE_EXPIRED
//                    SYNC -> NOT_AUTHENTICATED; anything else -> BAD_MESSAGE
//   AUTHORIZED_SYNC  SYNC -> SYNC_RESULT, UPDATE -> UPDATE_RESULT, stay
//                    anything else (a second AUTH_REQ or PROOF) -> BAD_MESSAGE
// Every ERROR except STORAGE_FULL after a valid proof ends the session (it disconnects after
// 2 s). A request rejected after AUTH_REQ is signalled on the box.
//
// The handler keeps no state across connections: a challenge and the authorization for SYNC
// belong to the connection they were created in and are deleted when it ends. No Arduino
// dependencies; the execution of access actions and the feedback are hooks.

#pragma once

#include <ArduinoJson.h>
#include <stdint.h>

#include "../access/ledger.h"
#include "../session/ble_session.h"
#include "authorization.h"

namespace request_handler {

// What the handler needs from the rest of the firmware (access_control.h). A missing
// CHECK_OUT, QUERY or SYNC hook answers STORAGE_ERROR, a missing UPDATE hook IGNORED.
struct Hooks {
  // Execute an authenticated request (records, latch, feedback): nullptr and the RESULT
  // fields ({"receipt":...}), or the error code.
  const char* (*checkIn)(const ledger::CheckIn& checkIn, JsonDocument* result);
  const char* (*checkOut)(const ledger::CheckOut& checkOut, JsonDocument* result);
  const char* (*query)(const ledger::Query& query, JsonDocument* result);
  // Feedback for a request rejected before it was executed. May be nullptr.
  void (*rejected)(const char* code);
  // Verifies and durably applies a backend-signed update; false means IGNORED.
  bool (*applyUpdate)(const char* signedUpdate);
  // Builds the next SYNC_RESULT (the oldest unacknowledged receipts); false means
  // STORAGE_ERROR.
  bool (*sync)(JsonDocument* reply);
};

class Handler {
 public:
  void begin(authorization::Authorization* authorization, const Hooks& hooks);

  // ble_session::RequestHandler: one message after HELLO_ACK.
  void onRequest(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  // Sends CHALLENGE_EXPIRED 10 s after the CHALLENGE and forgets ended connections. Call on
  // every loop(), after Session::update().
  void update(ble_session::Session& session, uint32_t nowMs);

  // For the tests and the log.
  bool authorized() const { return stage_ == Stage::kAuthorizedSync; }

 private:
  enum class Stage : uint8_t { kReady, kAwaitProof, kAuthorizedSync };

  void follow(const ble_session::Session& session);
  void handleReady(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  void handleAwaitProof(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  void handleAuthorized(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  void handleAuthRequest(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  void handleProof(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  const char* execute(JsonDocument* result);
  void handleUpdate(ble_session::Session& session, JsonObjectConst request, uint32_t nowMs);
  void handleSync(ble_session::Session& session, uint32_t nowMs);
  void reject(ble_session::Session& session, const char* code, uint32_t nowMs);

  authorization::Authorization* authorization_ = nullptr;
  Hooks hooks_ = {};
  uint32_t connection_ = 0;
  Stage stage_ = Stage::kReady;
  // READY accepts one UPDATE before the proof (section 10.1).
  bool updateUsed_ = false;
};

}  // namespace request_handler
