// usb_setup.cpp
//
// Implementation of setup mode and the USB provisioning commands (see usb_setup.h).

#include "usb_setup.h"

#include <Arduino.h>
#include <ArduinoJson.h>
#include <string.h>

#include "../access/access_control.h"
#include "../config/ble_config.h"
#include "../config/terminal_config.h"
#include "../crypto/b64u.h"
#include "../crypto/hardware_random.h"
#include "../crypto/p256.h"
#include "../device/terminal_clock.h"
#include "../device/terminal_store.h"
#include "../session/tls_certificate.h"
#include "provisioning_bundle.h"

namespace usb_setup {
namespace {

// The setup input must read LOW this many times, 2 ms apart, so that noise on an open pin
// does not start setup mode.
constexpr int kSetupSamples = 5;
constexpr uint32_t kSetupSampleDelayMs = 2;

// The built-in RGB LED of the Nano ESP32 is active LOW.
constexpr uint8_t kLedOn = LOW;
constexpr uint8_t kLedOff = HIGH;

bool inSetupMode = false;
bool isProvisioned = false;
provisioning::TerminalConfig config;

char line[terminal_config::kMaxCommandLength + 1];
size_t lineLength = 0;
bool lineTooLong = false;

void logLine(const char* message) {
  Serial.print("[setup] ");
  Serial.println(message);
}

// True if a certificate is stored that belongs to the stored identity key.
bool certificateUsable() {
  uint8_t privateKey[p256::kPrivateKeyLength];
  uint8_t publicKey[p256::kPublicKeyLength];
  const bool hasKey = terminal_store::loadIdentity(privateKey, publicKey);
  p256::wipe(privateKey, sizeof(privateKey));
  uint8_t der[tls_certificate::kMaxDerLength];
  size_t length = 0;
  return hasKey && terminal_store::loadCertificate(der, sizeof(der), &length) &&
         tls_certificate::check(der, length, publicKey);
}

void setLed(bool blue) {
  pinMode(LED_RED, OUTPUT);
  pinMode(LED_GREEN, OUTPUT);
  pinMode(LED_BLUE, OUTPUT);
  digitalWrite(LED_RED, kLedOff);
  digitalWrite(LED_GREEN, kLedOff);
  digitalWrite(LED_BLUE, blue ? kLedOn : kLedOff);
}

// The configuration of an unprovisioned terminal: no IDs, factory default label.
void resetConfig() {
  memset(&config, 0, sizeof(config));
  strncpy(config.label, ble_config::kDefaultLocalName, sizeof(config.label) - 1);
}

void loadConfig() {
  isProvisioned = terminal_store::loadConfig(&config);
  if (!isProvisioned) resetConfig();
}

// ---------------------------------------------------------------------------
// Answers
// ---------------------------------------------------------------------------

void send(const JsonDocument& answer) {
  serializeJson(answer, Serial);
  Serial.println();
}

void sendError(const char* code) {
  JsonDocument answer;
  answer["ok"] = false;
  answer["error"] = code;
  send(answer);
}

void sendOk() {
  JsonDocument answer;
  answer["ok"] = true;
  send(answer);
}

// ---------------------------------------------------------------------------
// Commands
// ---------------------------------------------------------------------------

void handleStatus() {
  JsonDocument answer;
  answer["provisioned"] = isProvisioned;
  if (isProvisioned) {
    answer["tid"] = config.terminalId;
    answer["rid"] = config.resourceId;
  } else {
    answer["tid"] = nullptr;
    answer["rid"] = nullptr;
  }
  answer["label"] = config.label;
  // The event log: the newest event, the highest event the backend has acknowledged with a
  // signed UPDATE, and the events still waiting for upload (section 10.5).
  answer["lastEvent"] = access_control::lastEvent();
  answer["ack"] = access_control::acknowledgedEvent();
  answer["unacked"] = access_control::unacknowledgedEvents();
  answer["clock"] = terminal_clock::trusted() ? "TRUSTED" : "UNTRUSTED";
  answer["fw"] = terminal_config::kFirmwareVersion;
  answer["proto"] = terminal_config::kProtocolVersion;
  // Not in the contract table; receivers ignore unknown fields (section 3.2).
  answer["setupMode"] = inSetupMode;
  answer["certificate"] = certificateUsable();
  send(answer);
}

void sendPublicKey(const uint8_t publicKey[p256::kPublicKeyLength]) {
  char text[b64u::encodedLength(p256::kPublicKeyLength) + 1];
  if (!b64u::encode(publicKey, p256::kPublicKeyLength, text, sizeof(text))) {
    sendError("KEYGEN_FAILED");
    return;
  }
  JsonDocument answer;
  answer["publicKey"] = text;
  send(answer);
}

void handleKeygen() {
  if (isProvisioned) {
    sendError("ALREADY_PROVISIONED");
    return;
  }
  uint8_t privateKey[p256::kPrivateKeyLength];
  uint8_t publicKey[p256::kPublicKeyLength];
  // An existing key is returned again, so that a repeated keygen does not invalidate a
  // public key that was already copied to the backend.
  if (terminal_store::hasIdentity() && terminal_store::loadIdentity(privateKey, publicKey)) {
    p256::wipe(privateKey, sizeof(privateKey));
    sendPublicKey(publicKey);
    return;
  }
  if (!hardware_random::ready()) {
    sendError("RNG_UNAVAILABLE");
    return;
  }
  if (!p256::generateKeyPair(hardware_random::fill, privateKey, publicKey)) {
    sendError("KEYGEN_FAILED");
    return;
  }
  const bool saved = terminal_store::saveIdentity(privateKey, publicKey);
  p256::wipe(privateKey, sizeof(privateKey));
  if (!saved) {
    sendError("STORAGE_FAILED");
    return;
  }
  logLine("Identity key created.");
  sendPublicKey(publicKey);
}

// The provisioning itself (section 10.9); returns nullptr or the error code. Nothing is
// stored before the bundle and the new certificate have been checked.
const char* provision(JsonObjectConst command,
                      const uint8_t privateKey[p256::kPrivateKeyLength],
                      const uint8_t publicKey[p256::kPublicKeyLength]) {
  provisioning::TerminalConfig next = config;
  int64_t time = 0;
  const char* error =
      provisioning::readProvisionCommand(command, p256::isValidPublicKey, &next, &time);
  if (error != nullptr) return error;
  // A provisioned terminal only accepts a new bundle for itself, e.g. after a backend key
  // rotation (contract section 15.3). Another terminal ID needs a factory reset first.
  if (isProvisioned && next.terminalId != config.terminalId) return "OTHER_TERMINAL";

  // A new TLS certificate for the identity key, valid from the provisioning time (section
  // 8.2). Success is only reported for a certificate that checks out.
  if (!hardware_random::ready()) return "RNG_UNAVAILABLE";
  uint8_t der[tls_certificate::kMaxDerLength];
  size_t length = 0;
  if (!tls_certificate::create(privateKey, publicKey, next.terminalId, time,
                               hardware_random::fill, der, sizeof(der), &length) ||
      !tls_certificate::check(der, length, publicKey)) {
    return "CERTIFICATE_FAILED";
  }

  // The clock first: if it fails, nothing is stored.
  if (!terminal_clock::set(time)) return "CLOCK_UNAVAILABLE";
  if (!terminal_store::saveCertificate(der, length)) return "STORAGE_FAILED";
  if (!terminal_store::saveConfig(next)) return "STORAGE_FAILED";
  config = next;
  isProvisioned = true;
  return nullptr;
}

void handleProvision(JsonObjectConst command) {
  uint8_t privateKey[p256::kPrivateKeyLength];
  uint8_t publicKey[p256::kPublicKeyLength];
  if (!terminal_store::loadIdentity(privateKey, publicKey)) {
    p256::wipe(privateKey, sizeof(privateKey));
    sendError("NO_IDENTITY_KEY");
    return;
  }
  const char* error = provision(command, privateKey, publicKey);
  p256::wipe(privateKey, sizeof(privateKey));
  if (error != nullptr) {
    sendError(error);
    return;
  }
  logLine("Provisioned. Remove the setup jumper and restart.");
  sendOk();
}

void handleFactoryReset(JsonObjectConst command) {
  JsonVariantConst confirm = command["confirm"];
  if (!confirm.is<const char*>() || strcmp(confirm.as<const char*>(), "ERASE") != 0) {
    sendError("CONFIRM_REQUIRED");
    return;
  }
  // The records first: without them a later provisioning starts with an empty event log.
  if (!access_control::eraseRecords() || !terminal_store::erase()) {
    sendError("STORAGE_FAILED");
    return;
  }
  isProvisioned = false;
  resetConfig();
  logLine("Factory reset done.");
  sendOk();
}

void handleLine(const char* text, size_t length) {
  JsonDocument document;
  if (deserializeJson(document, text, length) != DeserializationError::Ok ||
      !document.is<JsonObjectConst>()) {
    sendError("BAD_JSON");
    return;
  }
  JsonObjectConst command = document.as<JsonObjectConst>();
  JsonVariantConst name = command["cmd"];
  if (!name.is<const char*>()) {
    sendError("UNKNOWN_COMMAND");
    return;
  }
  const char* cmd = name.as<const char*>();
  if (strcmp(cmd, "status") == 0) {
    handleStatus();
    return;
  }
#ifdef CHECKIN_FIXTURE_DEV
  if (!inSetupMode && access_control::handleFixtureCommand(cmd, command)) return;
#endif
  const bool known = strcmp(cmd, "keygen") == 0 || strcmp(cmd, "provision") == 0 ||
                     strcmp(cmd, "factoryReset") == 0;
  if (!known) {
    sendError("UNKNOWN_COMMAND");
  } else if (!inSetupMode) {
    sendError("SETUP_MODE_REQUIRED");
  } else if (strcmp(cmd, "keygen") == 0) {
    handleKeygen();
  } else if (strcmp(cmd, "provision") == 0) {
    handleProvision(command);
  } else {
    handleFactoryReset(command);
  }
}

}  // namespace

bool readSetupInput() {
  pinMode(terminal_config::kSetupPin, INPUT_PULLUP);
  delay(kSetupSampleDelayMs);
  for (int i = 0; i < kSetupSamples; ++i) {
    if (digitalRead(terminal_config::kSetupPin) != LOW) return false;
    delay(kSetupSampleDelayMs);
  }
  return true;
}

void begin(bool setupMode) {
  inSetupMode = setupMode;
  loadConfig();
  setLed(inSetupMode);
  if (inSetupMode) {
    logLine("SETUP MODE: BLE is off. Send one JSON command per line, e.g. {\"cmd\":\"status\"}.");
  } else if (!isProvisioned) {
    logLine("Not provisioned: no BLE access. Connect D4 to GND, restart and provision over USB.");
  }
}

void update() {
  while (Serial.available() > 0) {
    const int c = Serial.read();
    if (c == '\r') continue;
    if (c != '\n') {
      if (lineLength < terminal_config::kMaxCommandLength) {
        line[lineLength++] = static_cast<char>(c);
      } else {
        lineTooLong = true;
      }
      continue;
    }
    if (lineTooLong) {
      sendError("LINE_TOO_LONG");
    } else if (lineLength > 0) {
      line[lineLength] = '\0';
      handleLine(line, lineLength);
    }
    memset(line, 0, sizeof(line));
    lineLength = 0;
    lineTooLong = false;
  }
}

bool provisioned() { return isProvisioned; }

const char* label() { return config.label; }

}  // namespace usb_setup
