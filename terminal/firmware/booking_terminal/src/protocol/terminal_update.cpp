// terminal_update.cpp
//
// Implementation of the terminal update verification (see terminal_update.h).

#include "terminal_update.h"

#include "jws.h"

namespace terminal_update {

Result verifyAndParseSignedUpdate(const char* token, int64_t expectedTid, int64_t lastAcceptedIat,
                                  const provisioning::BackendKey* keys, size_t keyCount,
                                  Update* out) {
  if (out == nullptr) return Result::kInvalid;
  JsonDocument claims;
  if (jws::verify(token, jws::kMaxUpdateLength, jws::kTypeUpdate, keys, keyCount, &claims) !=
      jws::Result::kOk) {
    return Result::kInvalid;
  }
  // Integers only: is<int64_t>() is false for floats, booleans and strings.
  const JsonVariantConst tid = claims["tid"];
  const JsonVariantConst iat = claims["iat"];
  const JsonVariantConst ack = claims["ack"];
  if (!tid.is<int64_t>() || !iat.is<int64_t>() || !ack.is<int64_t>() || ack.as<int64_t>() < 0) {
    return Result::kInvalid;
  }
  const int64_t time = iat.as<int64_t>();
  // The DS3231 cannot hold other times; such an update cannot be genuine.
  if (time < provisioning::kMinTime || time > provisioning::kMaxTime) return Result::kInvalid;
  if (tid.as<int64_t>() != expectedTid) return Result::kWrongTerminal;
  if (time < lastAcceptedIat) return Result::kStale;
  out->iat = time;
  out->ack = ack.as<int64_t>();
  return Result::kOk;
}

}  // namespace terminal_update
