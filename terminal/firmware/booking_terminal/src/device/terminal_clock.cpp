// terminal_clock.cpp
//
// Implementation of the terminal clock (see terminal_clock.h).

#include "terminal_clock.h"

#include <Arduino.h>
#include <RTClib.h>
#include <Wire.h>

#include "clock_policy.h"
#include "terminal_store.h"

namespace terminal_clock {
namespace {

// A time read back right after setting may be this many seconds later.
constexpr int64_t kSetToleranceSeconds = 2;

RTC_DS3231 rtc;
bool found = false;
bool isTrusted = false;
// Last time stored as lastSeenTime, and when (millis) the clock was checked last.
int64_t lastSeenStored = 0;
uint32_t lastCheckMs = 0;

}  // namespace

bool begin() {
  Wire.begin();
  found = rtc.begin(&Wire);
  isTrusted = false;
  int64_t current = 0;
  int64_t lastSeen = 0;
  const bool running = found && !rtc.lostPower() && now(&current);
  const bool haveLastSeen = terminal_store::loadLastSeenTime(&lastSeen);
  isTrusted = clock_policy::trustedAtBoot(running, current, haveLastSeen, lastSeen);
  lastSeenStored = haveLastSeen ? lastSeen : 0;
  lastCheckMs = millis();
  if (isTrusted) saveLastSeen();
  return found;
}

bool trusted() { return isTrusted; }

bool now(int64_t* time) {
  if (!found) return false;
  *time = static_cast<int64_t>(rtc.now().unixtime());
  return true;
}

bool set(int64_t time) {
  if (!found || time < 0 || time > static_cast<int64_t>(UINT32_MAX)) return false;
  // adjust() also clears the "oscillator stopped" flag that lostPower() reads.
  rtc.adjust(DateTime(static_cast<uint32_t>(time)));
  int64_t readBack = 0;
  if (!now(&readBack) || readBack < time || readBack > time + kSetToleranceSeconds ||
      rtc.lostPower()) {
    isTrusted = false;
    return false;
  }
  if (!terminal_store::saveLastSeenTime(time)) {
    isTrusted = false;
    return false;
  }
  lastSeenStored = time;
  isTrusted = true;
  return true;
}

bool applyVerifiedTime(int64_t iat) {
  // A signed update is no freshness proof after the clock has lost its trust (section 10.6).
  if (!isTrusted) return true;
  int64_t current = 0;
  const bool readable = now(&current);
  int64_t target = 0;
  if (!clock_policy::correction(readable, current, iat, &target)) return true;
  return set(target);
}

bool saveLastSeen() {
  if (!isTrusted) return true;
  int64_t current = 0;
  // A clock behind the stored time has been set back or has stopped.
  if (!now(&current) || current < lastSeenStored) {
    isTrusted = false;
    return false;
  }
  if (!terminal_store::saveLastSeenTime(current)) return false;
  lastSeenStored = current;
  return true;
}

void update() {
  constexpr uint32_t kIntervalMs =
      static_cast<uint32_t>(clock_policy::kLastSeenIntervalSeconds) * 1000;
  if (!isTrusted || millis() - lastCheckMs < kIntervalMs) return;
  lastCheckMs = millis();
  saveLastSeen();
}

}  // namespace terminal_clock
