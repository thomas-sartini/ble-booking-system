// tls_certificate_tests.h
//
// Tests for the terminal's TLS certificate (tls_certificate.h), included by host_tests.cpp.
// With the environment variable TLS_CERT_OUT set, the certificate of the vector terminal key
// is also written to that file, so that run_host_tests.py can check it with OpenSSL.

#pragma once

#include <stdio.h>
#include <stdlib.h>

#include "../src/session/tls_certificate.h"

static std::string timeText(int64_t seconds) {
  char out[15] = {};
  return tls_certificate::formatTime(seconds, out) ? std::string(out) : std::string("error");
}

static void testCertificateTime() {
  CHECK(timeText(0) == "19700101000000");
  CHECK(timeText(1795698060) == "20261126130100");
  CHECK(timeText(951782400) == "20000229000000");  // leap day
  CHECK(timeText(2524607999) == "20491231235959");  // last UTCTime second
  CHECK(timeText(4102444800) == "21000101000000");
  CHECK(timeText(1795698060 + tls_certificate::kValiditySeconds) == "20361125130100");
  CHECK(timeText(-1) == "error");
}

static void testCertificateCreate() {
  const Bytes privateKey = fromHex(keyVector("terminal").privateHex);
  const Bytes publicKey = fromHex(keyVector("terminal").hex);
  const Bytes deviceKey = fromHex(keyVector("device").hex);
  uint8_t der[tls_certificate::kMaxDerLength];
  size_t length = 0;
  CHECK(tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, kCheckInTime,
                                testRandom, der, sizeof(der), &length));
  CHECK(length > 300 && length < tls_certificate::kMaxDerLength);
  CHECK(tls_certificate::check(der, length, publicKey.data()));
  // Another key, a changed byte, a cut or extended encoding: not ours or not usable.
  CHECK(!tls_certificate::check(der, length, deviceKey.data()));
  for (size_t i = 0; i < length; i += 7) {
    Bytes changed(der, der + length);
    changed[i] ^= 0x01;
    CHECK_MSG(!tls_certificate::check(changed.data(), changed.size(), publicKey.data()),
              std::to_string(i).c_str());
  }
  CHECK(!tls_certificate::check(der, length - 1, publicKey.data()));
  CHECK(!tls_certificate::check(der, 0, publicKey.data()));
  CHECK(!tls_certificate::check(nullptr, length, publicKey.data()));

  // A new certificate gets a new serial number.
  uint8_t second[tls_certificate::kMaxDerLength];
  size_t secondLength = 0;
  CHECK(tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, kCheckInTime,
                                testRandom, second, sizeof(second), &secondLength));
  CHECK(tls_certificate::check(second, secondLength, publicKey.data()));
  CHECK(!(secondLength == length && memcmp(second, der, length) == 0));

  // Refused: private and public key do not belong together, no room, bad input.
  size_t unused = 0;
  CHECK(!tls_certificate::create(privateKey.data(), deviceKey.data(), kVectorTid, kCheckInTime,
                                 testRandom, second, sizeof(second), &unused));
  CHECK(!tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, kCheckInTime,
                                 testRandom, second, 100, &unused));
  CHECK(!tls_certificate::create(privateKey.data(), publicKey.data(), 0, kCheckInTime,
                                 testRandom, second, sizeof(second), &unused));
  CHECK(!tls_certificate::create(privateKey.data(), publicKey.data(), kVectorTid, -5,
                                 testRandom, second, sizeof(second), &unused));

  if (const char* path = getenv("TLS_CERT_OUT")) {
    FILE* file = fopen(path, "wb");
    CHECK(file != nullptr && fwrite(der, 1, length, file) == length);
    if (file != nullptr) fclose(file);
  }
}

static void runTlsCertificateTests() {
  testCertificateTime();
  testCertificateCreate();
}
