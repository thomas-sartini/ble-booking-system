// ble_config.h
//
// Single source of the BLE discovery constants for the terminal firmware.
// The values follow the discovery contract in docs/ble-advertising-and-discovery.md
// (sections 4 to 6). Change them there first, then here.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace ble_config {

// BLE Booking Service UUID in its normal string form (contract section 4).
// All terminals advertise this same UUID; it identifies the discovery contract.
// It must match the mobile constants (Android: BleProtocolConstants.SERVICE_UUID).
// Changing it is a breaking change for every app version (contract section 8).
// The firmware converts it to the little-endian byte order BLE requires at startup.
constexpr char kServiceUuid[] = "fd698d10-c5c7-429b-9fb3-18a41dd73998";

// Display label sent in the Scan Response (contract section 5.2).
// It is not unique and not trusted: the app never makes decisions based on it.
// Use a neutral label in plain ASCII that reveals no person, room or equipment.
// The label is only changed here and by re-flashing; it cannot be changed over BLE.
constexpr char kLocalName[] = "Box 01";
constexpr size_t kLocalNameMaxLength = 20;
static_assert(sizeof(kLocalName) > 1, "kLocalName must not be empty");
static_assert(sizeof(kLocalName) - 1 <= kLocalNameMaxLength,
              "kLocalName must have at most 20 characters (contract section 5.2)");

// Advertising interval in BLE units of 0.625 ms (contract section 6: 100 to 250 ms).
// 244 * 0.625 ms = 152.5 ms, a value from Apple's accessory design guidelines.
constexpr uint16_t kAdvertisingIntervalUnits = 244;
static_assert(kAdvertisingIntervalUnits >= 160 && kAdvertisingIntervalUnits <= 400,
              "Advertising interval must be between 100 ms (160) and 250 ms (400)");

// How long to wait for the BLE stack to confirm each start step before treating it
// as failed. The stack normally answers within a few milliseconds.
constexpr uint32_t kAdvertisingStepTimeoutMs = 1000;

// Delay before a failed advertising start is retried (contract section 6).
constexpr uint32_t kAdvertisingRetryDelayMs = 2000;

}  // namespace ble_config
