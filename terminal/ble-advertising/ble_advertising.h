// ble_advertising.h
//
// BLE advertising for the terminal, as defined in the discovery contract
// docs/ble-advertising-and-discovery.md (sections 5 and 6).
//
// The terminal is a connectable BLE peripheral. It advertises the shared
// BLE Booking Service UUID and sends its display label in the Scan Response.
// While a phone is connected the terminal does not advertise, so only one
// phone can be connected at a time. After the phone disconnects, advertising
// restarts immediately. A failed start is reported and retried after a delay.
//
// The module has no GATT service yet: a phone can connect, but it finds no
// project service or characteristics. Discovery data is never trusted; the
// terminal is verified only later, over GATT.
//
// Threading: the BLE stack reports events from its own task. The callbacks
// only record these events; all state changes and serial output happen in
// update(), which runs in the Arduino loop task.
//
// The module is a namespace rather than a class because the ESP32 has one BLE
// radio and the stack callbacks are plain C functions without an object.

#pragma once

#include <stdint.h>

namespace ble_advertising {

// Lifecycle of the advertising module. Every change is logged on the serial console.
enum class State : uint8_t {
  kNotStarted,   // begin() has not run yet.
  kFailed,       // Invalid configuration, BLE stack unavailable or TX power not set;
                 // nothing is advertised. Needs a fix and a reset.
  kConfiguring,  // Advertising data and Scan Response are being passed to the stack.
  kStarting,     // Advertising start was requested; waiting for the stack to confirm.
  kAdvertising,  // Advertising; the terminal can be discovered and connected.
  kConnected,    // A phone is connected; the controller has stopped advertising.
  kRetryWait,    // A start step failed; waiting before the next attempt.
};

// Initializes the BLE stack and starts advertising. Call once from setup().
// Returns false if the configuration is invalid, the BLE stack could not be
// started or the TX power could not be set. Then nothing is advertised; these
// cases need a fix or a reset, and update() does nothing.
bool begin();

// Processes stack events and drives retries and restarts. Call on every loop().
// It never blocks.
void update();

// Current state, e.g. for diagnostics or future LED feedback.
State state();

// Readable name of a state, for log output.
const char* stateName(State state);

}  // namespace ble_advertising
