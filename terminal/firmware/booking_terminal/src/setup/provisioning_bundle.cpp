// provisioning_bundle.cpp
//
// Implementation of the provisioning rules (see provisioning_bundle.h).

#include "provisioning_bundle.h"

#include <string.h>

#include "../crypto/b64u.h"

namespace provisioning {
namespace {

// A JSON integer within [min, max]. Floats (7.0), booleans and strings are rejected.
bool readInteger(JsonVariantConst value, int64_t min, int64_t max, int64_t* out) {
  if (!value.is<int64_t>()) return false;
  const int64_t number = value.as<int64_t>();
  if (number < min || number > max) return false;
  *out = number;
  return true;
}

// Copies a JSON string of at most `maxLength` characters, including the terminating zero.
bool readString(JsonVariantConst value, size_t maxLength, char* out) {
  if (!value.is<const char*>()) return false;
  const char* text = value.as<const char*>();
  const size_t length = strlen(text);
  if (length > maxLength) return false;
  memcpy(out, text, length + 1);
  return true;
}

const char* readBackendKeys(JsonVariantConst value, PublicKeyCheck isValidPublicKey,
                            TerminalConfig* config) {
  if (!value.is<JsonArrayConst>()) return "BAD_BACKEND_KEYS";
  JsonArrayConst keys = value.as<JsonArrayConst>();
  if (keys.size() == 0 || keys.size() > kMaxBackendKeys) return "BAD_BACKEND_KEYS";
  config->backendKeyCount = 0;
  for (JsonVariantConst entry : keys) {
    if (!entry.is<JsonObjectConst>()) return "BAD_BACKEND_KEYS";
    BackendKey& key = config->backendKeys[config->backendKeyCount];
    if (!readString(entry["kid"], kMaxKidLength, key.kid) || !isValidKid(key.kid)) {
      return "BAD_KID";
    }
    for (uint8_t i = 0; i < config->backendKeyCount; ++i) {
      if (strcmp(config->backendKeys[i].kid, key.kid) == 0) return "DUPLICATE_KID";
    }
    JsonVariantConst publicKey = entry["publicKey"];
    if (!publicKey.is<const char*>() ||
        !b64u::decodeExact(publicKey.as<const char*>(), key.publicKey, p256::kPublicKeyLength) ||
        !isValidPublicKey(key.publicKey)) {
      return "BAD_PUBLIC_KEY";
    }
    ++config->backendKeyCount;
  }
  return nullptr;
}

}  // namespace

bool isValidLabel(const char* label) {
  const size_t length = label == nullptr ? 0 : strlen(label);
  if (length == 0 || length > kMaxLabelLength) return false;
  for (size_t i = 0; i < length; ++i) {
    if (label[i] < 0x20 || label[i] > 0x7E) return false;
  }
  return true;
}

bool isValidKid(const char* kid) {
  const size_t length = kid == nullptr ? 0 : strlen(kid);
  if (length == 0 || length > kMaxKidLength) return false;
  for (size_t i = 0; i < length; ++i) {
    const char c = kid[i];
    if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-')) return false;
  }
  return true;
}

const char* readProvisionCommand(JsonObjectConst command, PublicKeyCheck isValidPublicKey,
                                 TerminalConfig* config, int64_t* time) {
  JsonVariantConst bundleValue = command["bundle"];
  if (!bundleValue.is<JsonObjectConst>()) return "BAD_BUNDLE";
  JsonObjectConst bundle = bundleValue.as<JsonObjectConst>();

  // Work on a copy, so that `config` stays unchanged on any error.
  TerminalConfig next = *config;
  if (!readInteger(bundle["terminalId"], 1, INT64_MAX, &next.terminalId)) {
    return "BAD_TERMINAL_ID";
  }
  if (!readInteger(bundle["resourceId"], 1, INT64_MAX, &next.resourceId)) {
    return "BAD_RESOURCE_ID";
  }
  const char* error = readBackendKeys(bundle["backendKeys"], isValidPublicKey, &next);
  if (error != nullptr) return error;
  int64_t nextTime = 0;
  if (!readInteger(bundle["time"], kMinTime, kMaxTime, &nextTime)) return "BAD_TIME";

  JsonVariantConst label = command["label"];
  if (!label.isNull()) {
    if (!readString(label, kMaxLabelLength, next.label) || !isValidLabel(next.label)) {
      return "BAD_LABEL";
    }
  }
  *config = next;
  *time = nextTime;
  return nullptr;
}

}  // namespace provisioning
