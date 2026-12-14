// tls_server.h
//
// The terminal's TLS server over the L2CAP channel (docs/specs/ble/protocol.md, section 8),
// with mbedTLS 2.28 of the board package. That version has no TLS 1.3 server and no RFC 9266
// exporter, so the terminal uses the restricted TLS 1.2 profile of section 8.1 and the proof
// mode NO_EXPORTER of section 8.3 (cb = "-"):
//
//   version       TLS 1.2 only
//   cipher suite  TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256 only
//   group         secp256r1; server signature ecdsa_secp256r1_sha256
//   required      Extended Master Secret (RFC 7627): a ClientHello without it is refused
//   off           renegotiation (secure renegotiation indication still sent), compression,
//                 session resumption (no session cache, no tickets), client certificates
//   certificate   the terminal's self-signed certificate (tls_certificate.h)
//
// Every L2CAP channel gets a fresh full handshake; the context and all secrets are wiped on
// close(). The server does not touch the radio: the caller feeds the received ciphertext
// with receive(), drives the handshake with update() and sends what takeOutput() returns.
// No Arduino dependencies, so the host tests run a real TLS client against it.

#pragma once

#include <stddef.h>
#include <stdint.h>

#include "mbedtls/pk.h"
#include "mbedtls/ssl.h"
#include "mbedtls/x509_crt.h"
#include "../crypto/p256.h"

namespace tls_server {

// Ciphertext buffers. A full TLS record is at most 16 KiB + overhead, but no record of this
// protocol gets near that: application messages are at most 2050 bytes (section 7.3).
constexpr size_t kInputBufferSize = 6144;
constexpr size_t kOutputBufferSize = 6144;

enum class Status : uint8_t {
  kIdle,         // No connection (before open() or after close()).
  kHandshaking,  // Waiting for handshake records.
  kOpen,         // Handshake complete: application data may flow.
  kClosed,       // The client sent close_notify.
  kFailed,       // Handshake failure, fatal alert, integrity failure, overflow: close now.
};

class Server {
 public:
  Server() = default;
  Server(const Server&) = delete;
  Server& operator=(const Server&) = delete;
  ~Server();

  // Loads the certificate and the identity key once. Returns false if they do not parse or
  // do not belong together; then open() refuses.
  bool begin(const uint8_t* certificateDer, size_t certificateLength,
             const uint8_t privateKey[p256::kPrivateKeyLength],
             const uint8_t publicKey[p256::kPublicKeyLength],
             p256::RandomSource random);

  // Starts a new connection (fresh context). Returns false if begin() failed or mbedTLS
  // cannot allocate the context.
  bool open();

  // Ciphertext from the phone. Returns false (and fails the connection) if it does not fit
  // into the input buffer.
  bool receive(const uint8_t* data, size_t length);

  // Advances the handshake or reads pending records. Call after receive() and on every loop.
  Status update();

  // Decrypted application data: copies up to `capacity` bytes. Returns the number of bytes,
  // 0 if none is pending. Only in kOpen.
  size_t read(uint8_t* out, size_t capacity);

  // Encrypts application data into the output buffer. Returns false if not kOpen or it does
  // not fit; the connection then fails.
  bool write(const uint8_t* data, size_t length);

  // Ciphertext for the phone: copies up to `capacity` bytes and removes them.
  size_t takeOutput(uint8_t* out, size_t capacity);
  size_t pendingOutput() const { return outputLength_; }

  // Queues close_notify (best effort) before the caller closes the channel.
  void closeNotify();
  // Frees the context and wipes every buffer. Safe to call in any state.
  void close();

  Status status() const { return status_; }
  // mbedTLS error of the last failure, 0 if none (for the log; never secret).
  int lastError() const { return lastError_; }

 private:
  static int sendCallback(void* context, const unsigned char* data, size_t length);
  static int receiveCallback(void* context, unsigned char* data, size_t length);
  static int randomCallback(void* context, unsigned char* output, size_t length);
  Status fail(int error);

  bool configured_ = false;
  p256::RandomSource random_ = nullptr;
  mbedtls_ssl_config config_;
  mbedtls_x509_crt certificate_;
  mbedtls_pk_context key_;

  bool contextActive_ = false;
  mbedtls_ssl_context ssl_;
  Status status_ = Status::kIdle;
  int lastError_ = 0;

  uint8_t input_[kInputBufferSize] = {};
  size_t inputLength_ = 0;
  uint8_t output_[kOutputBufferSize] = {};
  size_t outputLength_ = 0;
};

}  // namespace tls_server
