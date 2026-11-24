// ble_advertising.cpp
//
// Implementation of the terminal's BLE advertising (see ble_advertising.h).
//
// The BLE library of the Arduino ESP32 core (Bluedroid) is used to start the
// stack and to accept connections. The advertising itself is controlled with
// the ESP-IDF GAP functions, for two reasons:
//   1. The contract fixes the exact advertising bytes (section 5.1). Raw data
//      guarantees that the stack adds nothing, e.g. no TX power or name field.
//   2. BLEAdvertising::start() of this library returns nothing, so a failed
//      start would go unnoticed. The GAP events report a status for every step.
//
// Start sequence, driven by update():
//   kConfiguring  set advertising data and Scan Response, wait for both confirmations
//   kStarting     request the advertising start, wait for its confirmation
//   kAdvertising  done; the terminal is discoverable and connectable
// A failed or unconfirmed step leads to kRetryWait and a new attempt.

#include "ble_advertising.h"

#include <Arduino.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <esp_bt_main.h>
#include <esp_gap_ble_api.h>
#include <stdarg.h>

#include <atomic>

#include "ble_config.h"

namespace ble_advertising {
namespace {

// ---------------------------------------------------------------------------
// Advertising payload (contract sections 5.1 and 5.2)
// ---------------------------------------------------------------------------

// AD types and flag values from the Bluetooth Core Specification Supplement.
constexpr uint8_t kAdTypeFlags = 0x01;
constexpr uint8_t kAdTypeComplete128BitServiceUuids = 0x07;
constexpr uint8_t kAdTypeCompleteLocalName = 0x09;
// LE General Discoverable Mode (0x02) | BR/EDR Not Supported (0x04).
constexpr uint8_t kFlagsGeneralDiscoverableLeOnly = 0x06;

constexpr size_t kUuidLength = 16;
// A legacy advertising packet or Scan Response carries at most 31 bytes.
constexpr size_t kLegacyPayloadMaxLength = 31;

// Advertising packet: Flags (3 bytes) + 128-bit Service UUID list (2 + 16 bytes).
constexpr size_t kAdvertisingDataLength = 3 + 2 + kUuidLength;  // 21 bytes
// Scan Response: Local Name (2 header bytes + name).
constexpr size_t kScanResponseLength = 2 + sizeof(ble_config::kLocalName) - 1;
static_assert(kScanResponseLength <= kLegacyPayloadMaxLength,
              "Scan Response exceeds the 31-byte legacy limit");

uint8_t advertisingData[kAdvertisingDataLength];
uint8_t scanResponse[kScanResponseLength];

// Connectable, scannable, undirected legacy advertising (ADV_IND) on all three
// advertising channels, with the device's fixed public address (contract section 6).
// The transmit power is set separately in begin().
esp_ble_adv_params_t advertisingParams;

// ---------------------------------------------------------------------------
// Events from the BLE stack
// ---------------------------------------------------------------------------
// Written by the stack callbacks (BLE task), read and reset by update()
// (loop task). std::atomic makes this hand-over safe without locks.

// Status value meaning "no confirmation received yet".
constexpr int kNoStatus = -1;

std::atomic<int> advertisingDataStatus{kNoStatus};
std::atomic<int> scanResponseStatus{kNoStatus};
std::atomic<int> advertisingStartStatus{kNoStatus};
std::atomic<bool> connectPending{false};
std::atomic<bool> disconnectPending{false};
std::atomic<int> lastDisconnectReason{0};

// ---------------------------------------------------------------------------
// Module state (only used from the loop task)
// ---------------------------------------------------------------------------

State currentState = State::kNotStarted;
uint32_t stateEnteredMs = 0;

// ---------------------------------------------------------------------------
// Logging
// ---------------------------------------------------------------------------

// Prints one line with the module prefix. The output contains no keys,
// tickets or other secrets: this module does not handle any.
void logLine(const char* format, ...) {
  char message[160];
  va_list args;
  va_start(args, format);
  vsnprintf(message, sizeof(message), format, args);
  va_end(args);
  Serial.print("[ble-adv] ");
  Serial.println(message);
}

// Prints bytes as hex, e.g. "02 01 06 ...", for comparison with the contract tables.
void logBytes(const char* label, const uint8_t* bytes, size_t length) {
  char hex[kLegacyPayloadMaxLength * 3 + 1];
  size_t used = 0;
  for (size_t i = 0; i < length && used + 4 <= sizeof(hex); ++i) {
    used += snprintf(hex + used, sizeof(hex) - used, i == 0 ? "%02X" : " %02X", bytes[i]);
  }
  hex[used] = '\0';
  logLine("%s (%u bytes): %s", label, static_cast<unsigned>(length), hex);
}

// ---------------------------------------------------------------------------
// State handling
// ---------------------------------------------------------------------------

void enterState(State next) {
  if (next != currentState) {
    logLine("State: %s -> %s", stateName(currentState), stateName(next));
  }
  currentState = next;
  stateEnteredMs = millis();
}

uint32_t msInState() {
  // Unsigned subtraction stays correct when millis() wraps around after ~49 days.
  return millis() - stateEnteredMs;
}

// Reports a failed start step and schedules a new attempt (contract section 6).
void failAndRetry(const char* step, int code) {
  logLine("ERROR: %s failed (code %d). Retrying in %lu ms.", step, code,
          static_cast<unsigned long>(ble_config::kAdvertisingRetryDelayMs));
  // Leave the controller in a defined state. If advertising was not running,
  // this call fails harmlessly, so its result is ignored.
  esp_ble_gap_stop_advertising();
  enterState(State::kRetryWait);
}

// Step 1: hand the advertising data and the Scan Response to the stack.
void configureAdvertising() {
  advertisingDataStatus.store(kNoStatus);
  scanResponseStatus.store(kNoStatus);
  advertisingStartStatus.store(kNoStatus);

  esp_err_t err = esp_ble_gap_config_adv_data_raw(advertisingData, kAdvertisingDataLength);
  if (err != ESP_OK) {
    failAndRetry("Setting advertising data", err);
    return;
  }
  err = esp_ble_gap_config_scan_rsp_data_raw(scanResponse, kScanResponseLength);
  if (err != ESP_OK) {
    failAndRetry("Setting Scan Response", err);
    return;
  }
  enterState(State::kConfiguring);
}

// Step 2: request the advertising start, once the data is confirmed.
void requestAdvertisingStart() {
  esp_err_t err = esp_ble_gap_start_advertising(&advertisingParams);
  if (err != ESP_OK) {
    failAndRetry("Starting advertising", err);
    return;
  }
  enterState(State::kStarting);
}

// ---------------------------------------------------------------------------
// Payload construction
// ---------------------------------------------------------------------------

int hexValue(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

// Converts "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" into 16 bytes in BLE's
// little-endian order: the last byte of the string form comes first
// (contract section 5.3). Returns false if the string is malformed.
bool uuidToLittleEndian(const char* uuid, uint8_t out[kUuidLength]) {
  constexpr size_t kUuidStringLength = 36;
  if (strlen(uuid) != kUuidStringLength) return false;

  uint8_t bigEndian[kUuidLength];
  size_t byteIndex = 0;
  for (size_t i = 0; i < kUuidStringLength;) {
    if (i == 8 || i == 13 || i == 18 || i == 23) {
      if (uuid[i] != '-') return false;
      ++i;
      continue;
    }
    const int high = hexValue(uuid[i]);
    const int low = hexValue(uuid[i + 1]);
    if (high < 0 || low < 0) return false;
    bigEndian[byteIndex++] = static_cast<uint8_t>((high << 4) | low);
    i += 2;
  }
  for (size_t i = 0; i < kUuidLength; ++i) {
    out[i] = bigEndian[kUuidLength - 1 - i];
  }
  return true;
}

// Accepts only printable ASCII, so that every platform can show the label.
bool isPlainAscii(const char* text) {
  for (const char* c = text; *c != '\0'; ++c) {
    if (*c < 0x20 || *c > 0x7E) return false;
  }
  return true;
}

// Builds the advertising packet (section 5.1) and the Scan Response (section 5.2).
bool buildPayloads() {
  // Flags: 02 01 06
  advertisingData[0] = 2;  // Length: type byte + 1 data byte
  advertisingData[1] = kAdTypeFlags;
  advertisingData[2] = kFlagsGeneralDiscoverableLeOnly;
  // Complete list of 128-bit Service UUIDs: 11 07 <16 bytes, little-endian>
  advertisingData[3] = 1 + kUuidLength;  // Length: type byte + 16 data bytes = 0x11
  advertisingData[4] = kAdTypeComplete128BitServiceUuids;
  if (!uuidToLittleEndian(ble_config::kServiceUuid, &advertisingData[5])) {
    logLine("ERROR: ble_config::kServiceUuid is not a valid UUID string.");
    return false;
  }

  // Complete Local Name: <length> 09 <ASCII bytes>
  if (!isPlainAscii(ble_config::kLocalName)) {
    logLine("ERROR: ble_config::kLocalName must be plain printable ASCII.");
    return false;
  }
  const size_t nameLength = sizeof(ble_config::kLocalName) - 1;
  scanResponse[0] = static_cast<uint8_t>(1 + nameLength);  // Length: type byte + name
  scanResponse[1] = kAdTypeCompleteLocalName;
  memcpy(&scanResponse[2], ble_config::kLocalName, nameLength);
  return true;
}

void initAdvertisingParams() {
  memset(&advertisingParams, 0, sizeof(advertisingParams));
  advertisingParams.adv_int_min = ble_config::kAdvertisingIntervalUnits;
  advertisingParams.adv_int_max = ble_config::kAdvertisingIntervalUnits;
  advertisingParams.adv_type = ADV_TYPE_IND;
  advertisingParams.own_addr_type = BLE_ADDR_TYPE_PUBLIC;
  advertisingParams.channel_map = ADV_CHNL_ALL;
  advertisingParams.adv_filter_policy = ADV_FILTER_ALLOW_SCAN_ANY_CON_ANY;
}

// ---------------------------------------------------------------------------
// BLE stack callbacks (run in the BLE task: record the event, nothing else)
// ---------------------------------------------------------------------------

void onGapEvent(esp_gap_ble_cb_event_t event, esp_ble_gap_cb_param_t* param) {
  switch (event) {
    case ESP_GAP_BLE_ADV_DATA_RAW_SET_COMPLETE_EVT:
      advertisingDataStatus.store(param->adv_data_raw_cmpl.status);
      break;
    case ESP_GAP_BLE_SCAN_RSP_DATA_RAW_SET_COMPLETE_EVT:
      scanResponseStatus.store(param->scan_rsp_data_raw_cmpl.status);
      break;
    case ESP_GAP_BLE_ADV_START_COMPLETE_EVT:
      advertisingStartStatus.store(param->adv_start_cmpl.status);
      break;
    default:
      break;
  }
}

// Connection events from the GATT server. When a phone connects, the
// controller stops the connectable advertising by itself. This library does
// not restart it after a disconnect, so update() does that.
class ConnectionCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer* /*server*/) override { connectPending.store(true); }

  void onDisconnect(BLEServer* /*server*/, esp_ble_gatts_cb_param_t* param) override {
    lastDisconnectReason.store(param->disconnect.reason);
    disconnectPending.store(true);
  }
};

ConnectionCallbacks connectionCallbacks;

}  // namespace

// ---------------------------------------------------------------------------
// Public interface
// ---------------------------------------------------------------------------

bool begin() {
  logLine("Starting BLE advertising.");
  logLine("Service UUID: %s", ble_config::kServiceUuid);
  logLine("Local Name:   %s", ble_config::kLocalName);

  if (!buildPayloads()) {
    enterState(State::kFailed);
    return false;
  }
  logBytes("Advertising data", advertisingData, kAdvertisingDataLength);
  logBytes("Scan Response", scanResponse, kScanResponseLength);
  initAdvertisingParams();

  // Start the controller and the Bluedroid host. The name given here is also the
  // GAP Device Name that a phone can read after connecting.
  BLEDevice::init(ble_config::kLocalName);
  // BLEDevice::init() does not report errors and marks itself as initialized even
  // when it fails, so the host status is checked directly.
  if (esp_bluedroid_get_status() != ESP_BLUEDROID_STATUS_ENABLED) {
    logLine("ERROR: BLE stack could not be started. Reset the terminal.");
    enterState(State::kFailed);
    return false;
  }

  // Reduced transmit power (see ble_config.h). DEFAULT covers connections, ADV the
  // advertising. If the power cannot be set and confirmed, the terminal does not
  // advertise at all: it must not be visible from further away than the team decided.
  const esp_err_t defaultPowerErr =
      esp_ble_tx_power_set(ESP_BLE_PWR_TYPE_DEFAULT, ble_config::kTxPowerLevel);
  const esp_err_t advPowerErr =
      esp_ble_tx_power_set(ESP_BLE_PWR_TYPE_ADV, ble_config::kTxPowerLevel);
  if (defaultPowerErr != ESP_OK || advPowerErr != ESP_OK ||
      esp_ble_tx_power_get(ESP_BLE_PWR_TYPE_ADV) != ble_config::kTxPowerLevel) {
    logLine("ERROR: TX power could not be set to %d dBm. No advertising. Reset the terminal.",
            ble_config::kTxPowerDbm);
    enterState(State::kFailed);
    return false;
  }
  logLine("TX power:     %d dBm", ble_config::kTxPowerDbm);

  BLEDevice::setCustomGapHandler(onGapEvent);

  // A GATT server is needed to accept connections and to receive connect and
  // disconnect events. It has no project service yet.
  BLEServer* server = BLEDevice::createServer();
  server->setCallbacks(&connectionCallbacks);

  configureAdvertising();
  return true;
}

void update() {
  if (currentState == State::kNotStarted || currentState == State::kFailed) {
    return;
  }

  // Connection events first: they can arrive in any state.
  if (connectPending.exchange(false)) {
    logLine("Phone connected. Advertising stopped.");
    enterState(State::kConnected);
  }
  if (disconnectPending.exchange(false) && currentState == State::kConnected) {
    logLine("Phone disconnected (reason 0x%02X). Restarting advertising.",
            lastDisconnectReason.load());
    configureAdvertising();
    return;
  }

  switch (currentState) {
    case State::kConfiguring: {
      const int dataStatus = advertisingDataStatus.load();
      const int responseStatus = scanResponseStatus.load();
      if (dataStatus != kNoStatus && dataStatus != ESP_BT_STATUS_SUCCESS) {
        failAndRetry("Setting advertising data", dataStatus);
      } else if (responseStatus != kNoStatus && responseStatus != ESP_BT_STATUS_SUCCESS) {
        failAndRetry("Setting Scan Response", responseStatus);
      } else if (dataStatus == ESP_BT_STATUS_SUCCESS &&
                 responseStatus == ESP_BT_STATUS_SUCCESS) {
        requestAdvertisingStart();
      } else if (msInState() > ble_config::kAdvertisingStepTimeoutMs) {
        failAndRetry("Confirming advertising data (timeout)", kNoStatus);
      }
      break;
    }

    case State::kStarting: {
      const int status = advertisingStartStatus.load();
      if (status == ESP_BT_STATUS_SUCCESS) {
        logLine("Advertising every %lu.%lu ms. Terminal is discoverable.",
                static_cast<unsigned long>(ble_config::kAdvertisingIntervalUnits * 625UL / 1000),
                static_cast<unsigned long>(ble_config::kAdvertisingIntervalUnits * 625UL % 1000 / 100));
        enterState(State::kAdvertising);
      } else if (status != kNoStatus) {
        failAndRetry("Starting advertising", status);
      } else if (msInState() > ble_config::kAdvertisingStepTimeoutMs) {
        failAndRetry("Confirming advertising start (timeout)", kNoStatus);
      }
      break;
    }

    case State::kRetryWait:
      if (msInState() >= ble_config::kAdvertisingRetryDelayMs) {
        logLine("Retrying advertising start.");
        configureAdvertising();
      }
      break;

    case State::kAdvertising:
    case State::kConnected:
    case State::kNotStarted:
    case State::kFailed:
      break;
  }
}

State state() { return currentState; }

const char* stateName(State state) {
  switch (state) {
    case State::kNotStarted:  return "NotStarted";
    case State::kFailed:      return "Failed";
    case State::kConfiguring: return "Configuring";
    case State::kStarting:    return "Starting";
    case State::kAdvertising: return "Advertising";
    case State::kConnected:   return "Connected";
    case State::kRetryWait:   return "RetryWait";
  }
  return "Unknown";
}

}  // namespace ble_advertising
