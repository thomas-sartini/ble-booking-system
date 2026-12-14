// json_records.cpp
//
// Implementation of the RFC 7464 message delimitation (see json_records.h).

#include "json_records.h"

#include <string.h>

namespace json_records {

void Reader::reset() {
  wipe();
  inMessage_ = false;
  complete_ = false;
  startedMs_ = 0;
}

void Reader::wipe() {
  volatile char* p = body_;
  for (size_t i = 0; i < sizeof(body_); ++i) p[i] = 0;
  length_ = 0;
}

Result Reader::push(const uint8_t* data, size_t length, size_t* consumed, uint32_t nowMs) {
  *consumed = 0;
  if (complete_) {
    // The previous message has been handled: start over.
    wipe();
    complete_ = false;
  }
  for (size_t i = 0; i < length; ++i) {
    const uint8_t byte = data[i];
    *consumed = i + 1;
    if (!inMessage_) {
      if (byte != kRecordSeparator) return Result::kViolation;
      inMessage_ = true;
      startedMs_ = nowMs;
      length_ = 0;
      continue;
    }
    if (byte == kLineFeed) {
      inMessage_ = false;
      if (length_ == 0 || !isValidUtf8(body_, length_)) return Result::kViolation;
      body_[length_] = '\0';
      complete_ = true;
      return Result::kMessage;
    }
    if (byte == kRecordSeparator || byte == '\r') return Result::kViolation;
    if (length_ >= kMaxBodyLength) return Result::kViolation;
    body_[length_++] = static_cast<char>(byte);
  }
  return Result::kNeedMore;
}

bool Reader::timedOut(uint32_t nowMs) const {
  return inMessage_ && nowMs - startedMs_ >= kIncompleteTimeoutMs;
}

bool isValidUtf8(const char* text, size_t length) {
  const uint8_t* s = reinterpret_cast<const uint8_t*>(text);
  size_t i = 0;
  while (i < length) {
    const uint8_t c = s[i];
    size_t extra = 0;
    uint32_t value = 0;
    uint32_t minimum = 0;
    if (c < 0x80) {
      ++i;
      continue;
    } else if ((c & 0xE0) == 0xC0) {
      extra = 1;
      value = c & 0x1F;
      minimum = 0x80;
    } else if ((c & 0xF0) == 0xE0) {
      extra = 2;
      value = c & 0x0F;
      minimum = 0x800;
    } else if ((c & 0xF8) == 0xF0) {
      extra = 3;
      value = c & 0x07;
      minimum = 0x10000;
    } else {
      return false;
    }
    if (i + extra >= length) return false;  // truncated sequence
    for (size_t k = 1; k <= extra; ++k) {
      if ((s[i + k] & 0xC0) != 0x80) return false;
      value = (value << 6) | (s[i + k] & 0x3F);
    }
    if (value < minimum || value > 0x10FFFF || (value >= 0xD800 && value <= 0xDFFF)) {
      return false;
    }
    i += extra + 1;
  }
  return true;
}

bool frame(const char* body, size_t length, uint8_t* out, size_t capacity, size_t* written) {
  if (body == nullptr || out == nullptr || written == nullptr || length == 0 ||
      length > kMaxBodyLength || capacity < length + 2) {
    return false;
  }
  for (size_t i = 0; i < length; ++i) {
    const char c = body[i];
    if (c == '\r' || c == '\n' || c == static_cast<char>(kRecordSeparator)) return false;
  }
  out[0] = kRecordSeparator;
  memcpy(out + 1, body, length);
  out[length + 1] = kLineFeed;
  *written = length + 2;
  return true;
}

}  // namespace json_records
