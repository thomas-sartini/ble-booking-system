// ble_uuid.h
//
// Conversion of 128-bit UUIDs from their string form to BLE byte order.
// No Arduino or BLE dependency, so it can be tested on a computer.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace ble_uuid {

constexpr size_t kLength = 16;

// Converts "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" into 16 bytes in BLE's
// little-endian order: the last byte of the string form comes first
// (docs/specs/ble/advertising-and-discovery.md, section 5.3).
// Returns false if the string is malformed.
bool toLittleEndian(const char* uuid, uint8_t out[kLength]);

}  // namespace ble_uuid
