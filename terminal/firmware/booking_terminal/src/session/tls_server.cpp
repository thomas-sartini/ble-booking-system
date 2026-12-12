// tls_server.cpp
//
// Implementation of the terminal's TLS 1.2 server (see tls_server.h).

#include "tls_server.h"

#include <string.h>

#include "mbedtls/ssl_internal.h"
#include "tls_certificate.h"

namespace tls_server {
namespace {

// The only permitted suite, group and signature hash (section 8.1).
const int kCipherSuites[] = {MBEDTLS_TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256, 0};
const mbedtls_ecp_group_id kCurves[] = {MBEDTLS_ECP_DP_SECP256R1, MBEDTLS_ECP_DP_NONE};
const int kSignatureHashes[] = {MBEDTLS_MD_SHA256, MBEDTLS_MD_NONE};

}  // namespace

Server::~Server() {
  close();
  if (configured_) {
    mbedtls_ssl_config_free(&config_);
    mbedtls_x509_crt_free(&certificate_);
    mbedtls_pk_free(&key_);
  }
}

bool Server::begin(const uint8_t* certificateDer, size_t certificateLength,
                   const uint8_t privateKey[p256::kPrivateKeyLength],
                   const uint8_t publicKey[p256::kPublicKeyLength],
                   p256::RandomSource random) {
  close();
  if (configured_) {
    mbedtls_ssl_config_free(&config_);
    mbedtls_x509_crt_free(&certificate_);
    mbedtls_pk_free(&key_);
    configured_ = false;
  }
  mbedtls_ssl_config_init(&config_);
  mbedtls_x509_crt_init(&certificate_);
  mbedtls_pk_init(&key_);
  configured_ = true;
  random_ = random;
  if (certificateDer == nullptr || random == nullptr ||
      !tls_certificate::check(certificateDer, certificateLength, publicKey) ||
      mbedtls_x509_crt_parse_der(&certificate_, certificateDer, certificateLength) != 0 ||
      !tls_certificate::loadKeyPair(&key_, privateKey, publicKey) ||
      mbedtls_ssl_config_defaults(&config_, MBEDTLS_SSL_IS_SERVER, MBEDTLS_SSL_TRANSPORT_STREAM,
                                  MBEDTLS_SSL_PRESET_DEFAULT) != 0) {
    random_ = nullptr;
    return false;
  }
  mbedtls_ssl_conf_min_version(&config_, MBEDTLS_SSL_MAJOR_VERSION_3, MBEDTLS_SSL_MINOR_VERSION_3);
  mbedtls_ssl_conf_max_version(&config_, MBEDTLS_SSL_MAJOR_VERSION_3, MBEDTLS_SSL_MINOR_VERSION_3);
  mbedtls_ssl_conf_ciphersuites(&config_, kCipherSuites);
  mbedtls_ssl_conf_curves(&config_, kCurves);
  mbedtls_ssl_conf_sig_hashes(&config_, kSignatureHashes);
  mbedtls_ssl_conf_extended_master_secret(&config_, MBEDTLS_SSL_EXTENDED_MS_ENABLED);
#if defined(MBEDTLS_SSL_RENEGOTIATION)
  mbedtls_ssl_conf_renegotiation(&config_, MBEDTLS_SSL_RENEGOTIATION_DISABLED);
#endif
  mbedtls_ssl_conf_legacy_renegotiation(&config_, MBEDTLS_SSL_LEGACY_NO_RENEGOTIATION);
#if defined(MBEDTLS_SSL_SESSION_TICKETS)
  // No ticket callbacks are set, so the server never issues or accepts a ticket.
  mbedtls_ssl_conf_session_tickets(&config_, MBEDTLS_SSL_SESSION_TICKETS_DISABLED);
#endif
  mbedtls_ssl_conf_authmode(&config_, MBEDTLS_SSL_VERIFY_NONE);
  mbedtls_ssl_conf_rng(&config_, randomCallback, this);
  if (mbedtls_ssl_conf_own_cert(&config_, &certificate_, &key_) != 0) {
    random_ = nullptr;
    return false;
  }
  return true;
}

bool Server::open() {
  close();
  if (random_ == nullptr) return false;
  mbedtls_ssl_init(&ssl_);
  contextActive_ = true;
  if (mbedtls_ssl_setup(&ssl_, &config_) != 0) {
    close();
    return false;
  }
  mbedtls_ssl_set_bio(&ssl_, this, sendCallback, receiveCallback, nullptr);
  status_ = Status::kHandshaking;
  return true;
}

bool Server::receive(const uint8_t* data, size_t length) {
  if (status_ != Status::kHandshaking && status_ != Status::kOpen) return false;
  if (length > sizeof(input_) - inputLength_) {
    fail(MBEDTLS_ERR_SSL_BUFFER_TOO_SMALL);
    return false;
  }
  memcpy(input_ + inputLength_, data, length);
  inputLength_ += length;
  return true;
}

Status Server::update() {
  if (status_ != Status::kHandshaking) return status_;
  while (ssl_.state != MBEDTLS_SSL_HANDSHAKE_OVER) {
    const int result = mbedtls_ssl_handshake_step(&ssl_);
    if (result == MBEDTLS_ERR_SSL_WANT_READ || result == MBEDTLS_ERR_SSL_WANT_WRITE) {
      return status_;
    }
    if (result != 0) return fail(result);
    // Section 8.1: Extended Master Secret MUST be negotiated. mbedTLS 2.28 accepts a client
    // without it, so the server checks right after the ClientHello and stops there.
    if (ssl_.handshake != nullptr && ssl_.state > MBEDTLS_SSL_CLIENT_HELLO &&
        ssl_.handshake->extended_ms != MBEDTLS_SSL_EXTENDED_MS_ENABLED) {
      mbedtls_ssl_send_alert_message(&ssl_, MBEDTLS_SSL_ALERT_LEVEL_FATAL,
                                     MBEDTLS_SSL_ALERT_MSG_HANDSHAKE_FAILURE);
      return fail(MBEDTLS_ERR_SSL_BAD_HS_CLIENT_HELLO);
    }
  }
  status_ = Status::kOpen;
  return status_;
}

size_t Server::read(uint8_t* out, size_t capacity) {
  if (status_ != Status::kOpen || out == nullptr || capacity == 0) return 0;
  const int result = mbedtls_ssl_read(&ssl_, out, capacity);
  if (result > 0) return static_cast<size_t>(result);
  if (result == MBEDTLS_ERR_SSL_WANT_READ || result == MBEDTLS_ERR_SSL_WANT_WRITE) return 0;
  if (result == MBEDTLS_ERR_SSL_PEER_CLOSE_NOTIFY || result == 0) {
    status_ = Status::kClosed;
    return 0;
  }
  fail(result);
  return 0;
}

bool Server::write(const uint8_t* data, size_t length) {
  if (status_ != Status::kOpen) return false;
  size_t done = 0;
  while (done < length) {
    const int result = mbedtls_ssl_write(&ssl_, data + done, length - done);
    if (result <= 0) {
      // WANT_WRITE means the output buffer is full: the message would be cut. Fail.
      fail(result == 0 ? MBEDTLS_ERR_SSL_INTERNAL_ERROR : result);
      return false;
    }
    done += static_cast<size_t>(result);
  }
  return true;
}

size_t Server::takeOutput(uint8_t* out, size_t capacity) {
  const size_t length = outputLength_ < capacity ? outputLength_ : capacity;
  if (length == 0 || out == nullptr) return 0;
  memcpy(out, output_, length);
  memmove(output_, output_ + length, outputLength_ - length);
  outputLength_ -= length;
  p256::wipe(output_ + outputLength_, length);
  return length;
}

void Server::closeNotify() {
  if (status_ == Status::kOpen) mbedtls_ssl_close_notify(&ssl_);
}

void Server::close() {
  if (contextActive_) {
    mbedtls_ssl_free(&ssl_);  // wipes keys and buffers of the context
    contextActive_ = false;
  }
  p256::wipe(input_, sizeof(input_));
  p256::wipe(output_, sizeof(output_));
  inputLength_ = 0;
  outputLength_ = 0;
  status_ = Status::kIdle;
  lastError_ = 0;
}

Status Server::fail(int error) {
  lastError_ = error;
  status_ = Status::kFailed;
  return status_;
}

int Server::sendCallback(void* context, const unsigned char* data, size_t length) {
  Server* server = static_cast<Server*>(context);
  const size_t room = sizeof(server->output_) - server->outputLength_;
  if (room == 0) return MBEDTLS_ERR_SSL_WANT_WRITE;
  const size_t count = length < room ? length : room;
  memcpy(server->output_ + server->outputLength_, data, count);
  server->outputLength_ += count;
  return static_cast<int>(count);
}

int Server::receiveCallback(void* context, unsigned char* data, size_t length) {
  Server* server = static_cast<Server*>(context);
  if (server->inputLength_ == 0) return MBEDTLS_ERR_SSL_WANT_READ;
  const size_t count = length < server->inputLength_ ? length : server->inputLength_;
  memcpy(data, server->input_, count);
  memmove(server->input_, server->input_ + count, server->inputLength_ - count);
  server->inputLength_ -= count;
  p256::wipe(server->input_ + server->inputLength_, count);
  return static_cast<int>(count);
}

int Server::randomCallback(void* context, unsigned char* output, size_t length) {
  static_cast<Server*>(context)->random_(output, length);
  return 0;
}

}  // namespace tls_server
