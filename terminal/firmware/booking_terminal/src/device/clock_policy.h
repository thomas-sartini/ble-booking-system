// clock_policy.h
//
// Rules for the terminal clock (docs/specs/ble/protocol.md, sections 10.2, 10.4 and 10.6),
// without hardware access, so that the host tests in tests/ check them directly.
// terminal_clock applies them to the DS3231.

#pragma once

#include <stdint.h>

namespace clock_policy {

// Allowed clock skew for nbf and exp (section 10.2, step 5).
constexpr int64_t kTicketSkewSeconds = 30;
// lastSeenTime is stored at least this often (section 10.5).
constexpr int64_t kLastSeenIntervalSeconds = 60;

// Trust at boot (section 10.6): TRUSTED only if the DS3231 answers, has kept its time
// (no power loss of the oscillator) and does not run behind the last time the terminal
// has seen. Without a stored last seen time (never provisioned) the clock is UNTRUSTED.
bool trustedAtBoot(bool rtcRunning, int64_t rtcNow, bool haveLastSeen, int64_t lastSeen);

// Ticket time checks of section 10.2, steps 4 and 5, in this order. Returns nullptr if the
// ticket may be used now, otherwise the error code: TIME_UNTRUSTED, TICKET_NOT_YET_VALID or
// TICKET_EXPIRED.
const char* checkTicketTime(bool trusted, int64_t now, int64_t nbf, int64_t exp);

// Time correction by a verified update (section 10.6). Returns true and the new clock time
// in `target` if the clock must be set: a TRUSTED clock only forward, never backwards; a
// clock that cannot be read (`trusted` false) to `iat`. terminal_clock calls it only for a
// TRUSTED clock: an UNTRUSTED one is never restored by an update.
bool correction(bool trusted, int64_t now, int64_t iat, int64_t* target);

// 'T' for a TRUSTED clock, 'U' otherwise (receipt field tq, section 9.6).
char timeQuality(bool trusted);

}  // namespace clock_policy
