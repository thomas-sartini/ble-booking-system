// b64u.h
//
// base64url without padding, as the protocol contract requires for all binary values in
// JSON (docs/specs/ble/protocol.md, section 3.2).
//
// The decoder is strict, so that every byte array has exactly one accepted string. It
// rejects padding, '+', '/', whitespace, any other character outside the URL-safe
// alphabet, a length with length mod 4 = 1 and non-canonical strings whose unused
// trailing bits are not zero.
//
// No Arduino dependencies: the host tests in tests/ use this module directly.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace b64u {

// Number of characters for `length` bytes (no terminating zero).
constexpr size_t encodedLength(size_t length) { return (length * 4 + 2) / 3; }

// Writes the encoding of `data` and a terminating zero to `out`.
// Returns false (and writes nothing) if `outSize` is smaller than
// encodedLength(length) + 1.
bool encode(const uint8_t* data, size_t length, char* out, size_t outSize);

// Decodes the first `textLength` characters of `text` into `out`.
// Returns false for an invalid string or if `out` has fewer than the decoded number of
// bytes; `*decodedLength` is then 0.
bool decode(const char* text, size_t textLength, uint8_t* out, size_t outSize,
            size_t* decodedLength);

// Decodes a zero-terminated string that must decode to exactly `length` bytes.
bool decodeExact(const char* text, uint8_t* out, size_t length);

}  // namespace b64u
