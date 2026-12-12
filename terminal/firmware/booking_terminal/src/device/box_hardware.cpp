// box_hardware.cpp
//
// Implementation of the latch, door contact and feedback modules (see box_hardware.h).

#include "box_hardware.h"

#include <Arduino.h>

#include "../config/terminal_config.h"

// ---------------------------------------------------------------------------
// Latch
// ---------------------------------------------------------------------------

namespace latch {
namespace {

// The servo is driven by an LEDC channel directly: ledcAttachPin() converts the pin name
// D9 to its GPIO number, whatever the "Pin Numbering" setting is.
constexpr uint8_t kChannel = 7;
constexpr uint32_t kFrequencyHz = 50;
constexpr uint8_t kResolutionBits = 14;
constexpr uint32_t kPeriodUs = 1000000 / kFrequencyHz;

Position targetPosition = Position::kUnknown;
bool attached = false;
bool isMoving = false;
uint32_t moveStartMs = 0;

uint32_t dutyForAngle(uint32_t angle) {
  const uint32_t pulseUs =
      terminal_config::kServoMinPulseUs +
      (terminal_config::kServoMaxPulseUs - terminal_config::kServoMinPulseUs) * angle / 180;
  return pulseUs * ((1u << kResolutionBits) - 1) / kPeriodUs;
}

void moveTo(Position position, uint32_t nowMs) {
  if (!attached) {
    ledcSetup(kChannel, kFrequencyHz, kResolutionBits);
    ledcAttachPin(terminal_config::kServoPin, kChannel);
    attached = true;
  }
  const uint32_t angle = position == Position::kLocked ? terminal_config::kLockedAngle
                                                        : terminal_config::kReleasedAngle;
  ledcWrite(kChannel, dutyForAngle(angle));
  targetPosition = position;
  isMoving = true;
  moveStartMs = nowMs;
}

}  // namespace

void begin() {
  pinMode(terminal_config::kServoPin, OUTPUT);
  digitalWrite(terminal_config::kServoPin, LOW);
}

void lock(uint32_t nowMs) { moveTo(Position::kLocked, nowMs); }

void release(uint32_t nowMs) { moveTo(Position::kReleased, nowMs); }

void update(uint32_t nowMs) {
  if (!isMoving || nowMs - moveStartMs < terminal_config::kServoMoveMs) return;
  // No signal after the move: the servo does not hum and does not push against a stop.
  ledcDetachPin(terminal_config::kServoPin);
  pinMode(terminal_config::kServoPin, OUTPUT);
  digitalWrite(terminal_config::kServoPin, LOW);
  attached = false;
  isMoving = false;
}

Position target() { return targetPosition; }

bool moving() { return isMoving; }

}  // namespace latch

// ---------------------------------------------------------------------------
// Door contact
// ---------------------------------------------------------------------------

namespace door {
namespace {

bool closedNow = false;
bool closedStable = false;
uint32_t closedSinceMs = 0;

}  // namespace

void begin() { pinMode(terminal_config::kDoorPin, INPUT_PULLUP); }

void update(uint32_t nowMs) {
  const bool reading = digitalRead(terminal_config::kDoorPin) == LOW;
  if (reading && !closedNow) closedSinceMs = nowMs;
  closedNow = reading;
  closedStable = closedNow && nowMs - closedSinceMs >= terminal_config::kDoorStableMs;
}

bool closed() { return closedStable && digitalRead(terminal_config::kDoorPin) == LOW; }

bool openNow() { return digitalRead(terminal_config::kDoorPin) != LOW; }

}  // namespace door

// ---------------------------------------------------------------------------
// Feedback
// ---------------------------------------------------------------------------

namespace feedback {
namespace {

// The built-in RGB LED of the Nano ESP32 is active LOW.
constexpr uint8_t kLedOn = LOW;
constexpr uint8_t kLedOff = HIGH;

constexpr uint32_t kIdlePeriodMs = 5000;
constexpr uint32_t kIdleBlinkMs = 100;
constexpr uint32_t kShortBeepMs = 100;
constexpr uint32_t kLongBeepMs = 400;
constexpr uint32_t kBeepGapMs = 150;

enum Color : uint8_t { kOff = 0, kRed = 1, kGreen = 2, kBlue = 4, kYellow = kRed | kGreen };

struct Signal {
  Color color;
  uint32_t lightMs;
  uint8_t beeps;
  uint32_t beepMs;
};

bool active = false;
Signal signal = {kOff, 0, 0, 0};
uint32_t signalStartMs = 0;

void setColor(uint8_t color) {
  digitalWrite(LED_RED, (color & kRed) ? kLedOn : kLedOff);
  digitalWrite(LED_GREEN, (color & kGreen) ? kLedOn : kLedOff);
  digitalWrite(LED_BLUE, (color & kBlue) ? kLedOn : kLedOff);
}

void start(const Signal& next, uint32_t nowMs) {
  signal = next;
  signalStartMs = nowMs;
  active = true;
}

}  // namespace

void begin() {
  pinMode(terminal_config::kBuzzerPin, OUTPUT);
  digitalWrite(terminal_config::kBuzzerPin, LOW);
  pinMode(LED_RED, OUTPUT);
  pinMode(LED_GREEN, OUTPUT);
  pinMode(LED_BLUE, OUTPUT);
  setColor(kOff);
}

void success(uint32_t nowMs) { start({kGreen, 3000, 1, kShortBeepMs}, nowMs); }

void rejected(uint32_t nowMs) { start({kRed, 2000, 3, kShortBeepMs}, nowMs); }

void doorOpen(uint32_t nowMs) { start({kYellow, 3000, 2, kLongBeepMs}, nowMs); }

void update(uint32_t nowMs, bool warning) {
  if (active) {
    const uint32_t elapsed = nowMs - signalStartMs;
    const uint32_t period = signal.beepMs + kBeepGapMs;
    const bool beep = elapsed / period < signal.beeps && elapsed % period < signal.beepMs;
    digitalWrite(terminal_config::kBuzzerPin, beep ? HIGH : LOW);
    if (elapsed < signal.lightMs) {
      setColor(signal.color);
      return;
    }
    active = false;
  }
  digitalWrite(terminal_config::kBuzzerPin, LOW);
  const bool blink = nowMs % kIdlePeriodMs < kIdleBlinkMs;
  setColor(blink ? (warning ? kYellow : kGreen) : kOff);
}

}  // namespace feedback
