// terminal_update.h
//
// Verification of the terminal update: the backend-signed acknowledgement and time that the
// app relays in an UPDATE message (docs/specs/ble/protocol.md, sections 6.2, 9.2 and 10.6).
//
// verifyAndParseSignedUpdate() has no side effects: it neither changes the clock nor the
// acknowledgement state. The caller applies a verified update
// (access_control::applyVerifiedUpdate(): clock, ack and iat).
//
// No Arduino dependencies apart from ArduinoJson and mbedTLS.

#pragma once

#include <stdint.h>

#include "../setup/provisioning_bundle.h"

namespace terminal_update {

struct Update {
  int64_t iat;  // Issue time = trusted time (Unix seconds).
  int64_t ack;  // Highest event number the backend has stored without gaps.
};

enum class Result : uint8_t {
  kOk,
  kInvalid,        // Not a valid update JWS of a provisioned backend key, or wrong claims.
  kWrongTerminal,  // Validly signed for another terminal.
  kStale,          // iat is older than the last accepted update.
};

// Accepts the update only if the JWS verifies (typ bk-update+jwt, known kid), the claims
// tid, iat and ack are integers (ack >= 0, iat in the range the clock can hold), tid is
// `expectedTid` and iat >= `lastAcceptedIat`. On kOk `out` is filled; otherwise it is left
// unchanged. An invalid update is ignored silently by the protocol (section 9.2).
Result verifyAndParseSignedUpdate(const char* jws, int64_t expectedTid, int64_t lastAcceptedIat,
                                  const provisioning::BackendKey* keys, size_t keyCount,
                                  Update* out);

}  // namespace terminal_update
