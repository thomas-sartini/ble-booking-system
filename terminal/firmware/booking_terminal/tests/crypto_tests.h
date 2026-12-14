// crypto_tests.h
//
// Tests for the P-256 and SHA-256 functions (p256.h) with the shared test vectors of
// tools/ble-ref/ble-test-vectors.json, plus helpers the later test files use (toHex, textBytes,
// decodeB64u, keyVector, testRandom). Included by host_tests.cpp.

#pragma once

#include <string>
#include <vector>

#include "../src/crypto/p256.h"

static std::string toHex(const uint8_t* data, size_t length) {
  static const char kDigits[] = "0123456789abcdef";
  std::string out;
  for (size_t i = 0; i < length; ++i) {
    out += kDigits[data[i] >> 4];
    out += kDigits[data[i] & 0x0F];
  }
  return out;
}

static Bytes textBytes(const std::string& text) { return Bytes(text.begin(), text.end()); }

static Bytes decodeB64u(const char* text) {
  Bytes out(strlen(text));
  size_t length = 0;
  if (!b64u::decode(text, strlen(text), out.data(), out.size(), &length)) return Bytes();
  out.resize(length);
  return out;
}

// A key of the test vectors by name ("backend", "terminal", "device", ...).
static const KeyVector& keyVector(const char* name) {
  for (const KeyVector& key : kKeyVectors) {
    if (strcmp(key.name, name) == 0) return key;
  }
  static const KeyVector kNone = {"", "", "", ""};
  return kNone;
}

// Pseudo-random bytes for blinding, challenges and certificate serial numbers. Results that
// the tests compare with the vectors must not depend on them.
static uint32_t prngState = 1;
static void testRandom(uint8_t* output, size_t length) {
  for (size_t i = 0; i < length; ++i) {
    prngState = prngState * 1103515245u + 12345u;
    output[i] = static_cast<uint8_t>(prngState >> 16);
  }
}

static void testSha256() {
  // FIPS 180-2, "abc".
  const Bytes abc = textBytes("abc");
  uint8_t hash[p256::kHashLength];
  CHECK(p256::sha256(abc.data(), abc.size(), hash));
  CHECK(toHex(hash, sizeof(hash)) ==
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
}

static void testKeyGeneration() {
  // The key is made from the first 32 random bytes, so a scripted source reproduces a vector.
  static Bytes script;
  static size_t position;
  script = fromHex(keyVector("terminal_ephemeral").privateHex);
  position = 0;
  struct Scripted {
    static void random(uint8_t* output, size_t length) {
      for (size_t i = 0; i < length; ++i) {
        output[i] = position < script.size() ? script[position++] : 0x5a;
      }
    }
  };
  uint8_t privateKey[p256::kPrivateKeyLength];
  uint8_t publicKey[p256::kPublicKeyLength];
  CHECK(p256::generateKeyPair(Scripted::random, privateKey, publicKey));
  CHECK(toHex(privateKey, sizeof(privateKey)) == keyVector("terminal_ephemeral").privateHex);
  CHECK(toHex(publicKey, sizeof(publicKey)) == keyVector("terminal_ephemeral").hex);

  // Two random key pairs differ, and each private key matches only its own public key.
  uint8_t otherPrivate[p256::kPrivateKeyLength];
  uint8_t otherPublic[p256::kPublicKeyLength];
  CHECK(p256::generateKeyPair(testRandom, privateKey, publicKey));
  CHECK(p256::generateKeyPair(testRandom, otherPrivate, otherPublic));
  CHECK(memcmp(privateKey, otherPrivate, sizeof(privateKey)) != 0);
  CHECK(p256::isValidPublicKey(publicKey) && p256::isValidPublicKey(otherPublic));
  CHECK(p256::keyPairMatches(privateKey, publicKey, testRandom));
  CHECK(!p256::keyPairMatches(privateKey, otherPublic, testRandom));
  CHECK(!p256::keyPairMatches(privateKey, publicKey, nullptr));
  // Without a random source nothing is created, and the outputs are zeroed.
  CHECK(!p256::generateKeyPair(nullptr, privateKey, publicKey));
  CHECK(Bytes(privateKey, privateKey + sizeof(privateKey)) == Bytes(sizeof(privateKey), 0));
}

static void testKeyPairVectors() {
  for (const KeyVector& key : kKeyVectors) {
    if (key.privateHex[0] == '\0') continue;
    CHECK_MSG(p256::keyPairMatches(fromHex(key.privateHex).data(), fromHex(key.hex).data(),
                                   testRandom),
              key.name);
  }
  // A private key of zero is not a valid scalar.
  const Bytes zero(p256::kPrivateKeyLength, 0);
  CHECK(!p256::keyPairMatches(zero.data(), fromHex(keyVector("terminal").hex).data(),
                              testRandom));
}

static void testSignatures() {
  for (const SignedVector& v : kSignedVectors) {
    const Bytes message = textBytes(v.message);
    CHECK(p256::verify(fromHex(keyVector(v.key).hex).data(), message.data(), message.size(),
                       decodeB64u(v.signature).data()));
  }
  for (const BadSignatureVector& v : kBadSignatureVectors) {
    const Bytes message = textBytes(v.message);
    const Bytes signature = decodeB64u(v.signature);
    const bool rejected =
        signature.size() != p256::kSignatureLength ||
        !p256::verify(fromHex(keyVector(v.key).hex).data(), message.data(), message.size(),
                      signature.data());
    CHECK_MSG(rejected, v.id);
  }

  // An own signature verifies with the terminal public key; changed data does not.
  const Bytes message = textBytes("BLEBK1|RCPT|7|3|1|test");
  const Bytes identity = fromHex(keyVector("terminal").privateHex);
  const Bytes publicKey = fromHex(keyVector("terminal").hex);
  uint8_t signature[p256::kSignatureLength];
  CHECK(p256::sign(identity.data(), message.data(), message.size(), testRandom, signature));
  CHECK(p256::verify(publicKey.data(), message.data(), message.size(), signature));
  Bytes changed = message;
  changed.back() ^= 1;
  CHECK(!p256::verify(publicKey.data(), changed.data(), changed.size(), signature));
  // r = 0 and s = n are outside [1, n - 1].
  uint8_t bad[p256::kSignatureLength];
  memcpy(bad, signature, sizeof(bad));
  memset(bad, 0, 32);
  CHECK(!p256::verify(publicKey.data(), message.data(), message.size(), bad));
  const Bytes n = fromHex("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551");
  memcpy(bad, signature, sizeof(bad));
  memcpy(bad + 32, n.data(), 32);
  CHECK(!p256::verify(publicKey.data(), message.data(), message.size(), bad));
  // A private key of zero is refused, and so is a missing random source.
  const Bytes zero(32, 0);
  CHECK(!p256::sign(zero.data(), message.data(), message.size(), testRandom, signature));
  CHECK(!p256::sign(identity.data(), message.data(), message.size(), nullptr, signature));
}

static void testPublicKeyValidation() {
  for (const KeyVector& key : kKeyVectors) {
    CHECK_MSG(p256::isValidPublicKey(fromHex(key.hex).data()), key.name);
  }
  for (const BadB64uVector& v : kBadPublicKeyVectors) {
    const Bytes key = decodeB64u(v.input);
    const bool rejected =
        key.size() != p256::kPublicKeyLength || !p256::isValidPublicKey(key.data());
    CHECK_MSG(rejected, v.id);
  }
}

static void testWipe() {
  uint8_t secret[16];
  memset(secret, 0xa5, sizeof(secret));
  p256::wipe(secret, sizeof(secret));
  CHECK(Bytes(secret, secret + sizeof(secret)) == Bytes(sizeof(secret), 0));
}

static void runCryptoTests() {
  testSha256();
  testKeyGeneration();
  testKeyPairVectors();
  testSignatures();
  testPublicKeyValidation();
  testWipe();
}
