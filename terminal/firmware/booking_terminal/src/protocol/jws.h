// jws.h
//
// Verification of the backend-signed objects: JWS compact serialization with ES256
// (docs/specs/ble/protocol.md, sections 3.3 and 6). Used for the terminal update (section 6.2)
// and the check-in ticket (section 6.1).
//
// A token is accepted only if
//   - it has exactly three parts, each strict base64url,
//   - the header is a JSON object with exactly the members alg, kid and typ,
//   - alg is "ES256", typ the expected type and kid one of the provisioned backend keys,
//   - the signature is a raw 64-byte r || s that verifies with that key,
//   - the payload is a JSON object.
// The claims are returned unchecked: the caller checks the ones it needs.
//
// No Arduino dependencies apart from ArduinoJson and mbedTLS (p256.h).

#pragma once

#include <ArduinoJson.h>
#include <stddef.h>

#include "../setup/provisioning_bundle.h"

namespace jws {

constexpr char kTypeTicket[] = "bk-ticket+jwt";
constexpr char kTypeUpdate[] = "bk-update+jwt";
// Longest accepted tokens (contract section 3.4).
constexpr size_t kMaxTicketLength = 1024;
constexpr size_t kMaxUpdateLength = 512;

enum class Result : uint8_t {
  kOk,
  kFormat,      // Not three strict base64url parts, or too long.
  kHeader,      // Header not exactly {alg, kid, typ}, alg not ES256 or wrong typ.
  kUnknownKey,  // kid is not a provisioned backend key.
  kSignature,   // The signature does not verify.
  kPayload,     // The payload is not a JSON object.
};

// Verifies `token` and fills `claims` with the payload. `claims` is only valid for kOk.
Result verify(const char* token, size_t maxLength, const char* type,
              const provisioning::BackendKey* keys, size_t keyCount, JsonDocument* claims);

}  // namespace jws
