// ble_uuid.cpp
//
// Implementation of the UUID conversion (see ble_uuid.h).

#include "ble_uuid.h"

#include <string.h>

namespace ble_uuid {
namespace {

int hexValue(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

}  // namespace

bool toLittleEndian(const char* uuid, uint8_t out[kLength]) {
  constexpr size_t kStringLength = 36;
  if (strlen(uuid) != kStringLength) return false;

  uint8_t bigEndian[kLength];
  size_t byteIndex = 0;
  for (size_t i = 0; i < kStringLength;) {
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
  for (size_t i = 0; i < kLength; ++i) {
    out[i] = bigEndian[kLength - 1 - i];
  }
  return true;
}

}  // namespace ble_uuid
