// ble_config.h
//
// Single source of the BLE constants for the terminal firmware.
// The values follow the discovery contract in docs/specs/ble/advertising-and-discovery.md
// (sections 4 to 6) and, for GATT and L2CAP, the protocol contract in
// docs/specs/ble/protocol.md (section 7.1). Change them there first, then here.

#pragma once

#include <esp_bt.h>
#include <stddef.h>
#include <stdint.h>

namespace ble_config {

// BLE Booking Service UUID in its normal string form (contract section 4).
// All terminals advertise this same UUID; it identifies the discovery contract.
// It must match the Service UUID constant in the mobile BLE layer.
// Changing it is a breaking change for every app version (contract section 8).
// The firmware converts it to the little-endian byte order BLE requires at startup.
constexpr char kServiceUuid[] = "fd698d10-c5c7-429b-9fb3-18a41dd73998";

// Display label sent in the Scan Response (contract section 5.2).
// It is not unique and not trusted: the app never makes decisions based on it.
// The admin sets it during provisioning over USB (protocol contract section 10.9); it
// cannot be changed over BLE. Until then the terminal uses this factory default.
// A label is plain ASCII with 1 to 20 characters and reveals no person, room or equipment.
constexpr char kDefaultLocalName[] = "Lending Station";
constexpr size_t kLocalNameMaxLength = 20;
static_assert(sizeof(kDefaultLocalName) > 1, "kDefaultLocalName must not be empty");
static_assert(sizeof(kDefaultLocalName) - 1 <= kLocalNameMaxLength,
              "kDefaultLocalName must have at most 20 characters (contract section 5.2)");

// Advertising interval in BLE units of 0.625 ms (contract section 6: 100 to 250 ms).
// 244 * 0.625 ms = 152.5 ms, a value from Apple's accessory design guidelines.
constexpr uint16_t kAdvertisingIntervalUnits = 244;
static_assert(kAdvertisingIntervalUnits >= 160 && kAdvertisingIntervalUnits <= 400,
              "Advertising interval must be between 100 ms (160) and 250 ms (400)");

// Transmit power for advertising and connections: -24 dBm, the lowest level of the
// ESP32-S3. Team decision of 2026-11-20: it shortens the range so that mainly phones
// close to the terminal see it. It is no sharp limit; the app decides the distance by
// RSSI. The advertising bytes stay the same (they contain no TX power field).
// See contract section 6.
constexpr esp_power_level_t kTxPowerLevel = ESP_PWR_LVL_N24;
constexpr int kTxPowerDbm = -24;
// On the ESP32-S3 the levels are 3 dB apart, starting at -24 dBm for level 0.
static_assert(-24 + 3 * static_cast<int>(kTxPowerLevel) == kTxPowerDbm,
              "kTxPowerDbm does not match kTxPowerLevel");

// Delay before a failed advertising start is retried (contract section 6).
constexpr uint32_t kAdvertisingRetryDelayMs = 2000;

// LE_PSM characteristic of the Booking Service (protocol contract section 7.1): read only,
// value = the PSM of the L2CAP channel as 2 bytes, little endian. The old RX and TX
// characteristics of v1 are gone; application data runs only over the L2CAP channel.
constexpr char kPsmUuid[] = "3f596a06-9996-4c2c-86a0-2ab2dcf73531";

// PSM of the L2CAP credit-based channel. It must be in the LE dynamic range 0x0080-0x00FF;
// the app reads it from the characteristic, so the value itself is not part of the contract.
constexpr uint16_t kPsm = 0x0080;
static_assert(kPsm >= 0x0080 && kPsm <= 0x00FF, "PSM must be in the LE dynamic range");

// Largest SDU the terminal accepts on the channel. The stack splits SDUs into PDUs and
// handles the credits; the TLS stream does not depend on SDU boundaries (section 7.1).
constexpr uint16_t kCocMtu = 512;
static_assert(kCocMtu >= 23, "CoC MTU must be at least 23");

// Link settings the terminal asks for after a phone connects. The phone decides; without
// the request, some centrals (e.g. Windows) keep a long interval and short link-layer
// packets, and a 2048-byte message then does not arrive within the 2 s limit
// (section 3.4). Interval in units of 1.25 ms, supervision timeout in 10 ms.
constexpr uint16_t kConnIntervalMin = 6;     // 7.5 ms
constexpr uint16_t kConnIntervalMax = 12;    // 15 ms
constexpr uint16_t kConnLatency = 0;
constexpr uint16_t kConnSupervisionTimeout = 400;  // 4 s
// Largest link-layer payload (Data Length Extension), so that one L2CAP PDU fits into one
// packet instead of ten.
constexpr uint16_t kLinkDataLength = 251;

// Diagnostic log of the BLE link: "[ble-diag]" lines for connections, MTU, connection
// parameters, pairing attempts, L2CAP channel events and writes, each with its time, plus
// the uptime and reset reason when a phone connects. Added to debug the L2CAP setup of the
// app; set it to false once the link is stable. It never prints addresses, keys or
// payloads.
constexpr bool kLinkDiagnostics = true;

}  // namespace ble_config
