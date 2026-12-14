// terminal_clock.h
//
// The terminal clock: a DS3231 on I2C (SDA = A4, SCL = A5), UTC in Unix seconds
// (docs/specs/ble/protocol.md, section 10.6).
//
// The clock is TRUSTED only if the DS3231 answers, has not lost power and does not run
// behind the last time the terminal has seen (lastSeenTime in NVS). The rules themselves are
// in clock_policy.h. While TRUSTED the module stores lastSeenTime every 60 s and with every
// event, so that a clock set back while the terminal is off is noticed at the next boot.

#pragma once

#include <stdint.h>

namespace terminal_clock {

// Starts I2C and the DS3231 and decides whether the clock is trusted. Returns false if
// the DS3231 does not answer.
bool begin();

// True while the clock may be used for ticket checks and overdue loans.
bool trusted();

// Reads the current time. Returns false if the DS3231 does not answer.
bool now(int64_t* time);

// Sets the DS3231 to `time`, stores it as the last seen time and marks the clock trusted.
// Returns false if the clock could not be set or read back.
bool set(int64_t time);

// Applies the time of a verified terminal update (terminal_update.h, section 10.6): a
// TRUSTED clock is moved forward to `iat` if it is behind, never backwards. An UNTRUSTED
// clock is left alone and stays UNTRUSTED: updates can be replayed, so an iat is no proof of
// the current time (section 10.6, clock recovery limitation); only provisioning over USB
// makes it TRUSTED again. Returns false if the clock had to be set and could not be set.
bool applyVerifiedTime(int64_t iat);

// Stores the current time as lastSeenTime if the clock is TRUSTED. Call with every event.
// Returns false if the clock or NVS failed.
bool saveLastSeen();

// Stores lastSeenTime every 60 s and notices a DS3231 that runs backwards or stops; the
// clock is then UNTRUSTED. Call on every loop().
void update();

}  // namespace terminal_clock
