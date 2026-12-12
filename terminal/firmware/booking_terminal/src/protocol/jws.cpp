// jws.cpp
//
// Implementation of the JWS verification (see jws.h).

#include "jws.h"

#include <string.h>

#include "../crypto/b64u.h"
#include "../crypto/p256.h"

namespace jws {
namespace {

// {"alg":"ES256","kid":"<32 chars>","typ":"bk-ticket+jwt"} has 63 bytes.
constexpr size_t kMaxHeaderLength = 128;
constexpr size_t kMaxPayloadLength = (kMaxTicketLength * 3) / 4;

bool isString(JsonVariantConst value, const char* expected) {
  return value.is<const char*>() && strcmp(value.as<const char*>(), expected) == 0;
}

}  // namespace

Result verify(const char* token, size_t maxLength, const char* type,
              const provisioning::BackendKey* keys, size_t keyCount, JsonDocument* claims) {
  if (token == nullptr || claims == nullptr) return Result::kFormat;
  const size_t length = strnlen(token, maxLength + 1);
  if (length > maxLength || length > kMaxTicketLength) return Result::kFormat;

  // Exactly three parts.
  const char* firstDot = strchr(token, '.');
  const char* secondDot = firstDot == nullptr ? nullptr : strchr(firstDot + 1, '.');
  if (secondDot == nullptr || strchr(secondDot + 1, '.') != nullptr) return Result::kFormat;
  const size_t headerText = static_cast<size_t>(firstDot - token);
  const size_t payloadText = static_cast<size_t>(secondDot - firstDot - 1);
  const char* signatureText = secondDot + 1;

  uint8_t header[kMaxHeaderLength];
  uint8_t payload[kMaxPayloadLength];
  uint8_t signature[p256::kSignatureLength];
  size_t headerLength = 0;
  size_t payloadLength = 0;
  size_t signatureLength = 0;
  if (headerText == 0 || payloadText == 0 ||
      !b64u::decode(token, headerText, header, sizeof(header), &headerLength) ||
      !b64u::decode(firstDot + 1, payloadText, payload, sizeof(payload), &payloadLength) ||
      !b64u::decode(signatureText, strlen(signatureText), signature, sizeof(signature),
                    &signatureLength)) {
    return Result::kFormat;
  }
  if (signatureLength != sizeof(signature)) return Result::kSignature;

  JsonDocument headerJson;
  if (deserializeJson(headerJson, reinterpret_cast<const char*>(header), headerLength) !=
          DeserializationError::Ok ||
      !headerJson.is<JsonObject>()) {
    return Result::kHeader;
  }
  const JsonObjectConst members = headerJson.as<JsonObjectConst>();
  if (members.size() != 3 || !isString(members["alg"], "ES256") ||
      !isString(members["typ"], type) || !members["kid"].is<const char*>()) {
    return Result::kHeader;
  }
  const char* kid = members["kid"].as<const char*>();
  const provisioning::BackendKey* key = nullptr;
  for (size_t i = 0; i < keyCount; ++i) {
    if (strcmp(keys[i].kid, kid) == 0) key = &keys[i];
  }
  if (key == nullptr) return Result::kUnknownKey;

  // The signing input is the ASCII text of the first two parts.
  if (!p256::verify(key->publicKey, reinterpret_cast<const uint8_t*>(token),
                              static_cast<size_t>(secondDot - token), signature)) {
    return Result::kSignature;
  }
  claims->clear();
  if (deserializeJson(*claims, reinterpret_cast<const char*>(payload), payloadLength) !=
          DeserializationError::Ok ||
      !claims->is<JsonObject>()) {
    claims->clear();
    return Result::kPayload;
  }
  return Result::kOk;
}

}  // namespace jws
