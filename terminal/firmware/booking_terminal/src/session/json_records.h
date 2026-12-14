// json_records.h
//
// Application message delimitation inside TLS (docs/specs/ble/protocol.md, section 7.3): a
// strict profile of JSON Text Sequences (RFC 7464) in each direction:
//
//   0x1E || UTF-8 JSON object (compact, one line) || 0x0A
//
// The reader takes the decrypted byte stream with arbitrary read boundaries, several
// messages per read included, and returns one message body at a time. It enforces the
// 2048-byte body limit before buffering more and reports a violation for: a byte other than
// 0x1E where a message must start, a raw CR, a second 0x1E inside a message, an empty body,
// invalid UTF-8 or a body longer than 2048 bytes. The caller then closes the connection;
// malformed records are never skipped. A message still incomplete 2 s after its 0x1E is a
// violation too (timedOut()). Whether the body is a JSON object is checked by the caller.
//
// No Arduino dependencies, so the host tests in tests/ cover it.

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace json_records {

constexpr uint8_t kRecordSeparator = 0x1E;
constexpr uint8_t kLineFeed = 0x0A;
constexpr size_t kMaxBodyLength = 2048;  // section 3.4
constexpr uint32_t kIncompleteTimeoutMs = 2000;

enum class Result : uint8_t {
  kNeedMore,  // All bytes consumed, no complete message yet.
  kMessage,   // One message is complete: body() / length(). More bytes may follow.
  kViolation, // The stream breaks the format; close the connection.
};

class Reader {
 public:
  // Forgets everything (new connection).
  void reset();

  // Consumes bytes up to and including the end of the first complete message. `consumed`
  // tells how many; the caller passes the rest again after handling the message.
  Result push(const uint8_t* data, size_t length, size_t* consumed, uint32_t nowMs);

  // The body of the last complete message, NUL-terminated. Valid until the next push().
  const char* body() const { return body_; }
  size_t length() const { return length_; }

  // True if a message has started (0x1E seen) and is still incomplete after 2 s.
  bool timedOut(uint32_t nowMs) const;
  // Wipes the buffer (it may have held a ticket or a proof).
  void wipe();

 private:
  bool inMessage_ = false;
  bool complete_ = false;
  uint32_t startedMs_ = 0;
  size_t length_ = 0;
  char body_[kMaxBodyLength + 1] = {};
};

// True if `text[0..length)` is valid UTF-8 (no overlong forms, no surrogates, at most
// U+10FFFF).
bool isValidUtf8(const char* text, size_t length);

// Frames one message: 0x1E, the body, 0x0A. Returns false if the body is empty, longer than
// 2048 bytes, contains CR, LF or 0x1E, or does not fit into `capacity`.
bool frame(const char* body, size_t length, uint8_t* out, size_t capacity, size_t* written);

}  // namespace json_records
