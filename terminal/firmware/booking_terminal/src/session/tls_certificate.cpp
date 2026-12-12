// tls_certificate.cpp
//
// Implementation of the terminal's TLS certificate (see tls_certificate.h).

#include "tls_certificate.h"

#include <stdio.h>
#include <string.h>

#include "mbedtls/bignum.h"
#include "mbedtls/ecp.h"
#include "mbedtls/md.h"
#include "mbedtls/oid.h"
#include "mbedtls/pk.h"
#include "mbedtls/x509_crt.h"

namespace tls_certificate {
namespace {

constexpr size_t kSerialLength = 16;
constexpr int64_t kSecondsPerDay = 24 * 60 * 60;

// keyUsage = digitalSignature: BIT STRING, 7 unused bits, 0x80. Written by hand because
// mbedtls_x509write_crt_set_key_usage() of mbedTLS 2.28 needs SHA-1 for no good reason.
const unsigned char kKeyUsageDigitalSignature[] = {0x03, 0x02, 0x07, 0x80};
// extKeyUsage = SEQUENCE { id-kp-serverAuth (1.3.6.1.5.5.7.3.1) }.
const unsigned char kExtKeyUsageServerAuth[] = {0x30, 0x0a, 0x06, 0x08, 0x2b, 0x06,
                                                0x01, 0x05, 0x05, 0x07, 0x03, 0x01};

// mbedTLS random callback around the RandomSource of the caller.
int randomCallback(void* context, unsigned char* output, size_t length) {
  reinterpret_cast<p256::RandomSource>(context)(output, length);
  return 0;
}

// Days since 1970-01-01 -> civil date (proleptic Gregorian, H. Hinnant's algorithm).
void civilFromDays(int64_t days, int64_t* year, int* month, int* day) {
  days += 719468;
  const int64_t era = (days >= 0 ? days : days - 146096) / 146097;
  const int64_t dayOfEra = days - era * 146097;
  const int64_t yearOfEra =
      (dayOfEra - dayOfEra / 1460 + dayOfEra / 36524 - dayOfEra / 146096) / 365;
  const int64_t dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100);
  const int64_t mp = (5 * dayOfYear + 2) / 153;
  *day = static_cast<int>(dayOfYear - (153 * mp + 2) / 5 + 1);
  *month = static_cast<int>(mp < 10 ? mp + 3 : mp - 9);
  *year = yearOfEra + era * 400 + (*month <= 2 ? 1 : 0);
}

}  // namespace

bool loadKeyPair(mbedtls_pk_context* pk, const uint8_t privateKey[p256::kPrivateKeyLength],
             const uint8_t publicKey[p256::kPublicKeyLength]) {
  if (mbedtls_pk_setup(pk, mbedtls_pk_info_from_type(MBEDTLS_PK_ECKEY)) != 0) return false;
  mbedtls_ecp_keypair* pair = mbedtls_pk_ec(*pk);
  return mbedtls_ecp_group_load(&pair->grp, MBEDTLS_ECP_DP_SECP256R1) == 0 &&
         mbedtls_mpi_read_binary(&pair->d, privateKey, p256::kPrivateKeyLength) == 0 &&
         mbedtls_ecp_point_read_binary(&pair->grp, &pair->Q, publicKey,
                                       p256::kPublicKeyLength) == 0 &&
         mbedtls_ecp_check_pub_priv(pair, pair) == 0;
}

bool formatTime(int64_t unixSeconds, char out[15]) {
  if (unixSeconds < 0) return false;
  int64_t days = unixSeconds / kSecondsPerDay;
  const int64_t rest = unixSeconds % kSecondsPerDay;
  int64_t year = 0;
  int month = 0, day = 0;
  civilFromDays(days, &year, &month, &day);
  if (year > 9999) return false;
  snprintf(out, 15, "%04d%02d%02d%02d%02d%02d", static_cast<int>(year), month, day,
           static_cast<int>(rest / 3600), static_cast<int>(rest % 3600 / 60),
           static_cast<int>(rest % 60));
  return true;
}

bool create(const uint8_t privateKey[p256::kPrivateKeyLength],
            const uint8_t publicKey[p256::kPublicKeyLength], int64_t terminalId,
            int64_t notBefore, p256::RandomSource random, uint8_t* der,
            size_t capacity, size_t* length) {
  if (privateKey == nullptr || publicKey == nullptr || random == nullptr || der == nullptr ||
      length == nullptr || terminalId < 1) {
    return false;
  }
  char from[15];
  char until[15];
  char name[48];
  if (!formatTime(notBefore, from) || !formatTime(notBefore + kValiditySeconds, until)) {
    return false;
  }
  snprintf(name, sizeof(name), "CN=blebk-terminal-%lld", static_cast<long long>(terminalId));

  uint8_t serialBytes[kSerialLength];
  random(serialBytes, sizeof(serialBytes));
  serialBytes[0] &= 0x7f;  // positive
  serialBytes[0] |= 0x40;  // and full length, never zero

  mbedtls_pk_context key;
  mbedtls_mpi serial;
  mbedtls_x509write_cert writer;
  mbedtls_pk_init(&key);
  mbedtls_mpi_init(&serial);
  mbedtls_x509write_crt_init(&writer);

  int written = -1;
  if (loadKeyPair(&key, privateKey, publicKey) &&
      mbedtls_mpi_read_binary(&serial, serialBytes, sizeof(serialBytes)) == 0) {
    mbedtls_x509write_crt_set_version(&writer, MBEDTLS_X509_CRT_VERSION_3);
    mbedtls_x509write_crt_set_md_alg(&writer, MBEDTLS_MD_SHA256);
    mbedtls_x509write_crt_set_subject_key(&writer, &key);
    mbedtls_x509write_crt_set_issuer_key(&writer, &key);
    if (mbedtls_x509write_crt_set_subject_name(&writer, name) == 0 &&
        mbedtls_x509write_crt_set_issuer_name(&writer, name) == 0 &&
        mbedtls_x509write_crt_set_serial(&writer, &serial) == 0 &&
        mbedtls_x509write_crt_set_validity(&writer, from, until) == 0 &&
        mbedtls_x509write_crt_set_basic_constraints(&writer, 0, -1) == 0 &&
        mbedtls_x509write_crt_set_extension(
            &writer, MBEDTLS_OID_KEY_USAGE, MBEDTLS_OID_SIZE(MBEDTLS_OID_KEY_USAGE), 1,
            kKeyUsageDigitalSignature, sizeof(kKeyUsageDigitalSignature)) == 0 &&
        mbedtls_x509write_crt_set_extension(
            &writer, MBEDTLS_OID_EXTENDED_KEY_USAGE,
            MBEDTLS_OID_SIZE(MBEDTLS_OID_EXTENDED_KEY_USAGE), 0, kExtKeyUsageServerAuth,
            sizeof(kExtKeyUsageServerAuth)) == 0) {
      // Writes at the end of the buffer and returns the length.
      written = mbedtls_x509write_crt_der(&writer, der, capacity, randomCallback,
                                          reinterpret_cast<void*>(random));
    }
  }
  mbedtls_x509write_crt_free(&writer);
  mbedtls_mpi_free(&serial);
  mbedtls_pk_free(&key);  // also wipes the private scalar

  if (written <= 0 || static_cast<size_t>(written) > capacity) return false;
  memmove(der, der + capacity - written, static_cast<size_t>(written));
  *length = static_cast<size_t>(written);
  return true;
}

bool check(const uint8_t* der, size_t length,
           const uint8_t publicKey[p256::kPublicKeyLength]) {
  if (der == nullptr || length == 0 || length > kMaxDerLength || publicKey == nullptr) {
    return false;
  }
  mbedtls_x509_crt certificate;
  mbedtls_x509_crt_init(&certificate);
  bool ok = mbedtls_x509_crt_parse_der(&certificate, der, length) == 0 &&
            certificate.next == nullptr && certificate.version == 3 &&
            certificate.issuer_raw.len == certificate.subject_raw.len &&
            memcmp(certificate.issuer_raw.p, certificate.subject_raw.p,
                   certificate.subject_raw.len) == 0 &&
            certificate.ca_istrue == 0 &&
            mbedtls_pk_get_type(&certificate.pk) == MBEDTLS_PK_ECKEY &&
            mbedtls_x509_crt_check_key_usage(&certificate,
                                             MBEDTLS_X509_KU_DIGITAL_SIGNATURE) == 0 &&
            mbedtls_x509_crt_check_extended_key_usage(&certificate, MBEDTLS_OID_SERVER_AUTH,
                                                      MBEDTLS_OID_SIZE(MBEDTLS_OID_SERVER_AUTH)) ==
                0;
  if (ok) {
    // Exactly our key, on P-256.
    const mbedtls_ecp_keypair* pair = mbedtls_pk_ec(certificate.pk);
    uint8_t point[p256::kPublicKeyLength];
    size_t pointLength = 0;
    ok = pair->grp.id == MBEDTLS_ECP_DP_SECP256R1 &&
         mbedtls_ecp_point_write_binary(&pair->grp, &pair->Q, MBEDTLS_ECP_PF_UNCOMPRESSED,
                                        &pointLength, point, sizeof(point)) == 0 &&
         pointLength == sizeof(point) && memcmp(point, publicKey, sizeof(point)) == 0;
  }
  if (ok) {
    // Self-signed with SHA-256 by that key.
    const mbedtls_md_info_t* md = mbedtls_md_info_from_type(certificate.sig_md);
    uint8_t hash[32];
    ok = certificate.sig_md == MBEDTLS_MD_SHA256 && certificate.sig_pk == MBEDTLS_PK_ECDSA &&
         md != nullptr &&
         mbedtls_md(md, certificate.tbs.p, certificate.tbs.len, hash) == 0 &&
         mbedtls_pk_verify(&certificate.pk, MBEDTLS_MD_SHA256, hash, sizeof(hash),
                           certificate.sig.p, certificate.sig.len) == 0;
  }
  mbedtls_x509_crt_free(&certificate);
  return ok;
}

}  // namespace tls_certificate
