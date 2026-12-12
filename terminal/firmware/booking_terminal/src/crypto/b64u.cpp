// b64u.cpp
//
// Implementation of the strict base64url codec (see b64u.h).

#include "b64u.h"

#include <string.h>

namespace b64u {
namespace {

constexpr char kAlphabet[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
constexpr int kInvalid = -1;

int valueOf(char c) {
  if (c >= 'A' && c <= 'Z') return c - 'A';
  if (c >= 'a' && c <= 'z') return c - 'a' + 26;
  if (c >= '0' && c <= '9') return c - '0' + 52;
  if (c == '-') return 62;
  if (c == '_') return 63;
  return kInvalid;
}

}  // namespace

bool encode(const uint8_t* data, size_t length, char* out, size_t outSize) {
  if (out == nullptr || outSize < encodedLength(length) + 1) return false;
  if (data == nullptr && length > 0) return false;
  size_t used = 0;
  size_t i = 0;
  for (; i + 3 <= length; i += 3) {
    const uint32_t block = (uint32_t(data[i]) << 16) | (uint32_t(data[i + 1]) << 8) | data[i + 2];
    out[used++] = kAlphabet[(block >> 18) & 0x3F];
    out[used++] = kAlphabet[(block >> 12) & 0x3F];
    out[used++] = kAlphabet[(block >> 6) & 0x3F];
    out[used++] = kAlphabet[block & 0x3F];
  }
  const size_t rest = length - i;
  if (rest == 1) {
    const uint32_t block = uint32_t(data[i]) << 16;
    out[used++] = kAlphabet[(block >> 18) & 0x3F];
    out[used++] = kAlphabet[(block >> 12) & 0x3F];
  } else if (rest == 2) {
    const uint32_t block = (uint32_t(data[i]) << 16) | (uint32_t(data[i + 1]) << 8);
    out[used++] = kAlphabet[(block >> 18) & 0x3F];
    out[used++] = kAlphabet[(block >> 12) & 0x3F];
    out[used++] = kAlphabet[(block >> 6) & 0x3F];
  }
  out[used] = '\0';
  return true;
}

bool decode(const char* text, size_t textLength, uint8_t* out, size_t outSize,
            size_t* decodedLength) {
  if (decodedLength != nullptr) *decodedLength = 0;
  if (text == nullptr || (out == nullptr && textLength > 0)) return false;
  const size_t rest = textLength % 4;
  if (rest == 1) return false;  // No byte sequence encodes to this length.
  const size_t length = textLength / 4 * 3 + (rest == 0 ? 0 : rest - 1);
  if (length > outSize) return false;

  size_t written = 0;
  uint32_t block = 0;
  for (size_t i = 0; i < textLength; ++i) {
    const int value = valueOf(text[i]);
    if (value == kInvalid) return false;
    block = (block << 6) | static_cast<uint32_t>(value);
    if (i % 4 == 3) {
      out[written++] = static_cast<uint8_t>(block >> 16);
      out[written++] = static_cast<uint8_t>(block >> 8);
      out[written++] = static_cast<uint8_t>(block);
      block = 0;
    }
  }
  // The last group carries 12 bits (1 byte) or 18 bits (2 bytes). The unused low bits
  // must be zero, otherwise a second string would decode to the same bytes.
  if (rest == 2) {
    if ((block & 0x0F) != 0) return false;
    out[written++] = static_cast<uint8_t>(block >> 4);
  } else if (rest == 3) {
    if ((block & 0x03) != 0) return false;
    out[written++] = static_cast<uint8_t>(block >> 10);
    out[written++] = static_cast<uint8_t>(block >> 2);
  }
  if (decodedLength != nullptr) *decodedLength = written;
  return true;
}

bool decodeExact(const char* text, uint8_t* out, size_t length) {
  if (text == nullptr) return false;
  const size_t textLength = strlen(text);
  if (textLength != encodedLength(length)) return false;
  size_t decoded = 0;
  return decode(text, textLength, out, length, &decoded) && decoded == length;
}

}  // namespace b64u
