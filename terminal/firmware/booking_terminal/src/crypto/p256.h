// p256.h
//
// The public-key cryptography of the terminal, built on mbedTLS (docs/specs/ble/protocol.md,
// sections 3.2, 3.3 and 4): SHA-256, ECDSA on P-256 with raw r || s signatures, key pairs
// and key checks.
//
// Key formats:
//   public key    SEC1 uncompressed, 65 bytes: 0x04 || X || Y
//   private key   the 32-byte big-endian scalar
//   signature     64 bytes: r || s, each 32 bytes big endian
//
// Random numbers always come from the caller (a RandomSource). On the terminal that is the
// hardware RNG (hardware_random.h); the host tests in tests/ pass a deterministic source so
// that they can replay the shared test vectors. No Arduino or ESP-IDF dependencies apart
// from mbedTLS. Every function wipes its intermediate secrets before it returns.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace p256 {

constexpr size_t kHashLength = 32;        // SHA-256
constexpr size_t kSignatureLength = 64;   // r || s
constexpr size_t kPrivateKeyLength = 32;  // scalar
constexpr size_t kPublicKeyLength = 65;   // 0x04 || X || Y

// Fills `output` with `length` random bytes.
typedef void (*RandomSource)(uint8_t* output, size_t length);

// SHA-256 of `data`.
bool sha256(const uint8_t* data, size_t length, uint8_t out[kHashLength]);

// Creates a new key pair from `random`. On failure both outputs are zeroed.
bool generateKeyPair(RandomSource random, uint8_t privateKey[kPrivateKeyLength],
                     uint8_t publicKey[kPublicKeyLength]);

// True if `privateKey` is a valid scalar whose public key is `publicKey`. Used to check a
// key pair after reading it from storage. `random` blinds the point multiplication.
bool keyPairMatches(const uint8_t privateKey[kPrivateKeyLength],
                    const uint8_t publicKey[kPublicKeyLength], RandomSource random);

// True if `publicKey` is an uncompressed point on P-256 (section 3.3).
bool isValidPublicKey(const uint8_t publicKey[kPublicKeyLength]);

// ECDSA-SHA256 over `message`, as raw r || s (section 3.2). The nonce is derived from the
// key and the message (RFC 6979), so a weak RNG cannot reveal the key; `random` only blinds
// the computation.
bool sign(const uint8_t privateKey[kPrivateKeyLength], const uint8_t* message, size_t length,
          RandomSource random, uint8_t signature[kSignatureLength]);

// Verifies a raw r || s signature. r and s must be in [1, n - 1]; a high s is accepted
// (section 3.3).
bool verify(const uint8_t publicKey[kPublicKeyLength], const uint8_t* message, size_t length,
            const uint8_t signature[kSignatureLength]);

// Overwrites secret data in a way the compiler cannot optimise away.
void wipe(void* data, size_t length);

}  // namespace p256
