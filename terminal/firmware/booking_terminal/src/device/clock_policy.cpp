// clock_policy.cpp
//
// Implementation of the clock rules (see clock_policy.h).

#include "clock_policy.h"

namespace clock_policy {

bool trustedAtBoot(bool rtcRunning, int64_t rtcNow, bool haveLastSeen, int64_t lastSeen) {
  return rtcRunning && haveLastSeen && rtcNow >= lastSeen;
}

const char* checkTicketTime(bool trusted, int64_t now, int64_t nbf, int64_t exp) {
  if (!trusted) return "TIME_UNTRUSTED";
  if (now < nbf - kTicketSkewSeconds) return "TICKET_NOT_YET_VALID";
  if (now > exp + kTicketSkewSeconds) return "TICKET_EXPIRED";
  return nullptr;
}

bool correction(bool trusted, int64_t now, int64_t iat, int64_t* target) {
  if (trusted && iat <= now) return false;
  *target = iat;
  return true;
}

char timeQuality(bool trusted) { return trusted ? 'T' : 'U'; }

}  // namespace clock_policy
