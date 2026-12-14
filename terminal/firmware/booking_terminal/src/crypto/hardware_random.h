// hardware_random.h
//
// The random number source of the terminal: the hardware RNG of the ESP32-S3.
//
// The hardware RNG is only a cryptographically secure generator while the radio is on
// (docs/specs/ble/protocol.md, section 4). The firmware therefore starts the BLE controller in
// every mode, also in setup mode, and refuses to create a key while ready() is false.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace hardware_random {

// True while the BLE controller is enabled, so that fill() delivers true random numbers.
bool ready();

// Fills `output` with `length` random bytes. Matches p256::RandomSource.
void fill(uint8_t* output, size_t length);

}  // namespace hardware_random
