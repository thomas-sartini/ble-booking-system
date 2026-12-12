// terminal_store.cpp
//
// Implementation of the persistent terminal data (see terminal_store.h).

#include "terminal_store.h"

#include <Preferences.h>
#include <string.h>

#include "../crypto/hardware_random.h"
#include "../session/tls_certificate.h"

namespace terminal_store {
namespace {

// NVS names have at most 15 characters.
constexpr char kNamespace[] = "terminal";
constexpr char kIdentityKey[] = "identity";
constexpr char kConfigKey[] = "config";
constexpr char kLastSeenKey[] = "lastSeen";
constexpr char kCertificateKey[] = "tlsCert";
constexpr char kUpdateStateKey[] = "updateState";

// Stored with every entry. A firmware that changes the layout must raise it; entries with
// another version are treated as missing.
constexpr uint8_t kFormatVersion = 1;

struct StoredIdentity {
  uint8_t version;
  uint8_t privateKey[p256::kPrivateKeyLength];
  uint8_t publicKey[p256::kPublicKeyLength];
};

struct StoredConfig {
  uint8_t version;
  provisioning::TerminalConfig config;
};

struct StoredUpdateState {
  uint8_t version;
  int64_t iat;
  int64_t ack;
};

Preferences preferences;
bool opened = false;

// Reads an entry of exactly the size of `out`.
template <typename T>
bool readEntry(const char* key, T* out) {
  if (!opened || preferences.getBytesLength(key) != sizeof(T)) return false;
  return preferences.getBytes(key, out, sizeof(T)) == sizeof(T) && out->version == kFormatVersion;
}

bool isTerminated(const char* text, size_t size) { return memchr(text, '\0', size) != nullptr; }

bool isValidConfig(const provisioning::TerminalConfig& config) {
  if (config.terminalId < 1 || config.resourceId < 1) return false;
  if (config.backendKeyCount < 1 || config.backendKeyCount > provisioning::kMaxBackendKeys) {
    return false;
  }
  for (uint8_t i = 0; i < config.backendKeyCount; ++i) {
    const provisioning::BackendKey& key = config.backendKeys[i];
    if (!isTerminated(key.kid, sizeof(key.kid)) || !provisioning::isValidKid(key.kid)) {
      return false;
    }
    if (!p256::isValidPublicKey(key.publicKey)) return false;
  }
  return isTerminated(config.label, sizeof(config.label)) &&
         provisioning::isValidLabel(config.label);
}

}  // namespace

bool begin() {
  if (!opened) opened = preferences.begin(kNamespace, false);
  return opened;
}

bool hasIdentity() { return opened && preferences.isKey(kIdentityKey); }

bool loadIdentity(uint8_t privateKey[p256::kPrivateKeyLength],
                  uint8_t publicKey[p256::kPublicKeyLength]) {
  StoredIdentity stored;
  bool ok = readEntry(kIdentityKey, &stored) &&
            p256::keyPairMatches(stored.privateKey, stored.publicKey, hardware_random::fill);
  if (ok) {
    memcpy(privateKey, stored.privateKey, sizeof(stored.privateKey));
    memcpy(publicKey, stored.publicKey, sizeof(stored.publicKey));
  }
  p256::wipe(&stored, sizeof(stored));
  return ok;
}

bool saveIdentity(const uint8_t privateKey[p256::kPrivateKeyLength],
                  const uint8_t publicKey[p256::kPublicKeyLength]) {
  if (!opened) return false;
  StoredIdentity stored;
  stored.version = kFormatVersion;
  memcpy(stored.privateKey, privateKey, sizeof(stored.privateKey));
  memcpy(stored.publicKey, publicKey, sizeof(stored.publicKey));
  bool ok = preferences.putBytes(kIdentityKey, &stored, sizeof(stored)) == sizeof(stored);
  p256::wipe(&stored, sizeof(stored));

  // Read back: a key that cannot be loaded later must not be handed out.
  uint8_t checkPrivate[p256::kPrivateKeyLength];
  uint8_t checkPublic[p256::kPublicKeyLength];
  ok = ok && loadIdentity(checkPrivate, checkPublic) &&
       memcmp(checkPrivate, privateKey, sizeof(checkPrivate)) == 0 &&
       memcmp(checkPublic, publicKey, sizeof(checkPublic)) == 0;
  p256::wipe(checkPrivate, sizeof(checkPrivate));
  return ok;
}

bool saveCertificate(const uint8_t* der, size_t length) {
  if (!opened || der == nullptr || length == 0) return false;
  if (preferences.putBytes(kCertificateKey, der, length) != length) return false;
  // Read back and compare, so that a certificate reported as saved can be loaded later.
  uint8_t check[tls_certificate::kMaxDerLength];
  size_t checkLength = 0;
  return length <= sizeof(check) && loadCertificate(check, sizeof(check), &checkLength) &&
         checkLength == length && memcmp(check, der, length) == 0;
}

bool loadCertificate(uint8_t* der, size_t capacity, size_t* length) {
  if (!opened || der == nullptr || length == nullptr) return false;
  const size_t stored = preferences.getBytesLength(kCertificateKey);
  if (stored == 0 || stored > capacity) return false;
  if (preferences.getBytes(kCertificateKey, der, stored) != stored) return false;
  *length = stored;
  return true;
}

bool loadConfig(provisioning::TerminalConfig* config) {
  StoredConfig stored;
  if (!readEntry(kConfigKey, &stored) || !isValidConfig(stored.config)) return false;
  *config = stored.config;
  return true;
}

bool saveConfig(const provisioning::TerminalConfig& config) {
  if (!opened || !isValidConfig(config)) return false;
  StoredConfig stored;
  memset(&stored, 0, sizeof(stored));  // No leftover bytes from the stack in the padding.
  stored.version = kFormatVersion;
  stored.config = config;
  if (preferences.putBytes(kConfigKey, &stored, sizeof(stored)) != sizeof(stored)) return false;
  // Read back and compare the stored bytes (comparing the structs would include padding).
  StoredConfig check;
  return readEntry(kConfigKey, &check) && memcmp(&check, &stored, sizeof(check)) == 0;
}

bool loadLastSeenTime(int64_t* time) {
  if (!opened || !preferences.isKey(kLastSeenKey)) return false;
  *time = preferences.getLong64(kLastSeenKey, 0);
  return true;
}

bool saveLastSeenTime(int64_t time) {
  return opened && preferences.putLong64(kLastSeenKey, time) == sizeof(int64_t);
}

bool loadUpdateState(int64_t* iat, int64_t* ack) {
  if (iat == nullptr || ack == nullptr) return false;
  StoredUpdateState state = {};
  if (!readEntry(kUpdateStateKey, &state) || state.iat < 0 || state.ack < 0) return false;
  *iat = state.iat;
  *ack = state.ack;
  return true;
}

bool saveUpdateState(int64_t iat, int64_t ack) {
  if (!opened || iat < 0 || ack < 0) return false;
  StoredUpdateState state = {};
  state.version = kFormatVersion;
  state.iat = iat;
  state.ack = ack;
  if (preferences.putBytes(kUpdateStateKey, &state, sizeof(state)) != sizeof(state)) return false;
  int64_t readIat = 0, readAck = 0;
  return loadUpdateState(&readIat, &readAck) && readIat == iat && readAck == ack;
}

bool erase() { return opened && preferences.clear(); }

}  // namespace terminal_store
