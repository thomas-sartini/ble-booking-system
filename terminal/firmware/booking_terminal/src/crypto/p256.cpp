// p256.cpp
//
// Implementation of the P-256 and SHA-256 functions (see p256.h).

#include "p256.h"

#include <mbedtls/ecdsa.h>
#include <mbedtls/ecp.h>
#include <mbedtls/md.h>
#include <mbedtls/platform_util.h>
#include <string.h>

namespace p256 {
namespace {

constexpr uint8_t kUncompressedPrefix = 0x04;
constexpr size_t kScalarLength = 32;

// mbedTLS expects a random callback with a context pointer; the context carries the
// caller's RandomSource.
struct RandomContext {
  RandomSource source;
};

int randomCallback(void* context, unsigned char* output, size_t length) {
  static_cast<RandomContext*>(context)->source(output, length);
  return 0;
}

// Owns an mbedTLS group, one point and three big numbers, and frees them on every return
// path. What the numbers hold depends on the function that uses the object.
class Curve {
 public:
  Curve() {
    mbedtls_ecp_group_init(&group);
    mbedtls_ecp_point_init(&point);
    mbedtls_mpi_init(&a);
    mbedtls_mpi_init(&b);
    mbedtls_mpi_init(&c);
    loaded = mbedtls_ecp_group_load(&group, MBEDTLS_ECP_DP_SECP256R1) == 0;
  }
  ~Curve() {
    // mbedtls_mpi_free() zeroes the limbs before it frees them.
    mbedtls_mpi_free(&c);
    mbedtls_mpi_free(&b);
    mbedtls_mpi_free(&a);
    mbedtls_ecp_point_free(&point);
    mbedtls_ecp_group_free(&group);
  }
  Curve(const Curve&) = delete;
  Curve& operator=(const Curve&) = delete;

  // Reads an uncompressed public key into `point` and checks that it is on the curve.
  bool readPublicKey(const uint8_t publicKey[kPublicKeyLength]) {
    // mbedTLS would also accept other encodings; the contract allows only this one.
    if (!loaded || publicKey[0] != kUncompressedPrefix) return false;
    return mbedtls_ecp_point_read_binary(&group, &point, publicKey, kPublicKeyLength) == 0 &&
           mbedtls_ecp_check_pubkey(&group, &point) == 0;
  }

  // Reads a private key into `number` and checks that it is in [1, n - 1].
  bool readPrivateKey(const uint8_t privateKey[kPrivateKeyLength], mbedtls_mpi* number) {
    return loaded && mbedtls_mpi_read_binary(number, privateKey, kPrivateKeyLength) == 0 &&
           mbedtls_ecp_check_privkey(&group, number) == 0;
  }

  // Writes `point` as an uncompressed public key.
  bool writePublicKey(uint8_t publicKey[kPublicKeyLength]) {
    size_t length = 0;
    return mbedtls_ecp_point_write_binary(&group, &point, MBEDTLS_ECP_PF_UNCOMPRESSED, &length,
                                          publicKey, kPublicKeyLength) == 0 &&
           length == kPublicKeyLength;
  }

  mbedtls_ecp_group group;
  mbedtls_ecp_point point;
  mbedtls_mpi a;
  mbedtls_mpi b;
  mbedtls_mpi c;
  bool loaded = false;
};

}  // namespace

bool sha256(const uint8_t* data, size_t length, uint8_t out[kHashLength]) {
  const mbedtls_md_info_t* info = mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
  return info != nullptr && mbedtls_md(info, data, length, out) == 0;
}

bool generateKeyPair(RandomSource random, uint8_t privateKey[kPrivateKeyLength],
                     uint8_t publicKey[kPublicKeyLength]) {
  wipe(privateKey, kPrivateKeyLength);
  wipe(publicKey, kPublicKeyLength);
  if (random == nullptr) return false;
  RandomContext context = {random};
  Curve curve;  // a = private key, point = public key
  const bool ok = curve.loaded &&
                  mbedtls_ecp_gen_keypair(&curve.group, &curve.a, &curve.point, randomCallback,
                                          &context) == 0 &&
                  mbedtls_mpi_write_binary(&curve.a, privateKey, kPrivateKeyLength) == 0 &&
                  curve.writePublicKey(publicKey);
  if (!ok) {
    wipe(privateKey, kPrivateKeyLength);
    wipe(publicKey, kPublicKeyLength);
  }
  return ok;
}

bool keyPairMatches(const uint8_t privateKey[kPrivateKeyLength],
                    const uint8_t publicKey[kPublicKeyLength], RandomSource random) {
  if (random == nullptr) return false;
  RandomContext context = {random};
  Curve curve;  // a = private key, point = a * G
  uint8_t derived[kPublicKeyLength];
  return curve.readPrivateKey(privateKey, &curve.a) &&
         mbedtls_ecp_mul(&curve.group, &curve.point, &curve.a, &curve.group.G, randomCallback,
                         &context) == 0 &&
         curve.writePublicKey(derived) && memcmp(derived, publicKey, kPublicKeyLength) == 0;
}

bool isValidPublicKey(const uint8_t publicKey[kPublicKeyLength]) {
  Curve curve;
  return curve.readPublicKey(publicKey);
}

bool sign(const uint8_t privateKey[kPrivateKeyLength], const uint8_t* message, size_t length,
          RandomSource random, uint8_t signature[kSignatureLength]) {
  wipe(signature, kSignatureLength);
  if (random == nullptr) return false;
  RandomContext context = {random};
  uint8_t hash[kHashLength];
  Curve curve;  // a = private key, b = r, c = s
  const bool ok =
      sha256(message, length, hash) && curve.readPrivateKey(privateKey, &curve.a) &&
      mbedtls_ecdsa_sign_det_ext(&curve.group, &curve.b, &curve.c, &curve.a, hash, sizeof(hash),
                                 MBEDTLS_MD_SHA256, randomCallback, &context) == 0 &&
      mbedtls_mpi_write_binary(&curve.b, signature, kScalarLength) == 0 &&
      mbedtls_mpi_write_binary(&curve.c, signature + kScalarLength, kScalarLength) == 0;
  if (!ok) wipe(signature, kSignatureLength);
  return ok;
}

bool verify(const uint8_t publicKey[kPublicKeyLength], const uint8_t* message, size_t length,
            const uint8_t signature[kSignatureLength]) {
  uint8_t hash[kHashLength];
  Curve curve;  // point = public key, b = r, c = s
  // mbedtls_ecdsa_verify() rejects an r or s outside [1, n - 1].
  return sha256(message, length, hash) && curve.readPublicKey(publicKey) &&
         mbedtls_mpi_read_binary(&curve.b, signature, kScalarLength) == 0 &&
         mbedtls_mpi_read_binary(&curve.c, signature + kScalarLength, kScalarLength) == 0 &&
         mbedtls_ecdsa_verify(&curve.group, hash, sizeof(hash), &curve.point, &curve.b,
                              &curve.c) == 0;
}

void wipe(void* data, size_t length) { mbedtls_platform_zeroize(data, length); }

}  // namespace p256
