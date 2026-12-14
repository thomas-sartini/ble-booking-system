// tls_certificate.h
//
// The TLS server certificate of the terminal (docs/specs/ble/protocol.md, sections 8.2, 10.5
// and 10.9): a self-signed X.509 v3 certificate for the existing P-256 identity key,
// created on the terminal during provisioning. No CA and no Internet are involved; the
// app trusts the certificate only because its public key equals the terminal key it got
// from the backend.
//
//   subject = issuer   CN=blebk-terminal-<tid>
//   serial             16 random bytes (positive)
//   validity           notBefore = provisioning time, notAfter = notBefore + 3652 days
//   basicConstraints   CA:FALSE
//   keyUsage           digitalSignature (critical)
//   extKeyUsage        serverAuth
//   signature          ecdsa-with-SHA256 by the identity key itself
//
// No Arduino dependencies: the host tests in tests/ create and check certificates with
// mbedTLS on the PC.

#pragma once

#include <stddef.h>
#include <stdint.h>

#include "mbedtls/pk.h"
#include "../crypto/p256.h"

namespace tls_certificate {

// Room for the DER encoding; a certificate as above has about 400 bytes.
constexpr size_t kMaxDerLength = 640;
// About 10 years (section 8.2: "proposed: 10 years").
constexpr int64_t kValiditySeconds = 3652LL * 24 * 60 * 60;

// Creates the certificate for the identity key pair. `notBefore` is the trusted
// provisioning time (Unix seconds). On success returns true and the DER bytes in
// der[0..*length). The private key is only used to sign.
bool create(const uint8_t privateKey[p256::kPrivateKeyLength],
            const uint8_t publicKey[p256::kPublicKeyLength], int64_t terminalId,
            int64_t notBefore, p256::RandomSource random, uint8_t* der,
            size_t capacity, size_t* length);

// True if `der` is a usable certificate of this terminal: it parses, is version 3, holds
// exactly `publicKey` on P-256, is not a CA, allows digitalSignature and serverAuth, and its
// self-signature verifies with that key.
bool check(const uint8_t* der, size_t length,
           const uint8_t publicKey[p256::kPublicKeyLength]);

// Loads the identity key pair into `pk` (initialised by the caller) and checks that the two
// halves belong together. Also used by the TLS server.
bool loadKeyPair(mbedtls_pk_context* pk, const uint8_t privateKey[p256::kPrivateKeyLength],
                 const uint8_t publicKey[p256::kPublicKeyLength]);

// "YYYYMMDDhhmmss" in UTC, as mbedTLS expects it for the validity. Exposed for the tests.
bool formatTime(int64_t unixSeconds, char out[15]);

}  // namespace tls_certificate
