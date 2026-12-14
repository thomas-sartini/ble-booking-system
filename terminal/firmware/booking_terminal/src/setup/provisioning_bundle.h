// provisioning_bundle.h
//
// Terminal configuration and the rules for the provisioning command
// {"cmd":"provision","bundle":{...},"label":"..."} (docs/specs/ble/protocol.md,
// sections 3, 10.9 and 15.1).
//
// No Arduino dependencies apart from the header-only ArduinoJson library, so the host
// tests in tests/ check these rules directly. The check that a public key is a point on the
// curve is passed in (p256::isValidPublicKey on the terminal).

#pragma once

#include <ArduinoJson.h>
#include <stddef.h>
#include <stdint.h>

#include "../crypto/p256.h"

namespace provisioning {

// The current backend key and, during a key rotation, the next one (contract section 15.3).
constexpr size_t kMaxBackendKeys = 2;
// kid: [a-z0-9-]{1,32} (contract section 3.1).
constexpr size_t kMaxKidLength = 32;
// Local Name rules of the discovery contract (section 5.2): plain ASCII, 1 to 20 characters.
constexpr size_t kMaxLabelLength = 20;
// Plausible range for the backend time. The DS3231 counts only up to the year 2099.
constexpr int64_t kMinTime = 1767225600;  // 2026-01-01 00:00:00 UTC
constexpr int64_t kMaxTime = 4102444799;  // 2099-12-31 23:59:59 UTC

struct BackendKey {
  char kid[kMaxKidLength + 1];
  uint8_t publicKey[p256::kPublicKeyLength];
};

// Everything the terminal keeps from provisioning, apart from its own identity key.
struct TerminalConfig {
  int64_t terminalId;
  int64_t resourceId;
  uint8_t backendKeyCount;
  BackendKey backendKeys[kMaxBackendKeys];
  char label[kMaxLabelLength + 1];
};

typedef bool (*PublicKeyCheck)(const uint8_t publicKey[p256::kPublicKeyLength]);

// Label: printable ASCII, 1 to 20 characters (discovery contract section 5.2).
bool isValidLabel(const char* label);
// kid: [a-z0-9-]{1,32} (contract section 3.1).
bool isValidKid(const char* kid);

// Reads the bundle and the optional label of a provision command.
//
// `config` must hold the current configuration (or zeroes and the default label): the
// label stays unchanged if the command has none. Unknown fields are ignored, as the
// contract requires (section 3.2). On success the function returns nullptr and fills
// `config` and `time`. Otherwise it returns an error code for the answer and leaves
// both unchanged.
const char* readProvisionCommand(JsonObjectConst command, PublicKeyCheck isValidPublicKey,
                                 TerminalConfig* config, int64_t* time);

}  // namespace provisioning
