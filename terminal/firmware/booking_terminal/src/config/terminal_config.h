// terminal_config.h
//
// Terminal constants that are not about BLE (those are in ble_config.h).

#pragma once

#include <Arduino.h>
#include <stddef.h>
#include <stdint.h>

namespace terminal_config {

// Reported by {"cmd":"status"} (docs/api/ble-protocol.md, section 10.9).
constexpr char kFirmwareVersion[] = "0.1.0";
constexpr int kProtocolVersion = 4;

// Setup input (contract section 10.9): a jumper wire from this pin to GND during boot
// selects setup mode. The pin uses the internal pull-up, so it reads HIGH without the
// jumper. The name D4 is used instead of a number, because the number depends on the
// "Pin Numbering" setting of the board.
constexpr uint8_t kSetupPin = D4;

// Box hardware (docs/verification/terminal-hardware-prototype.md). Pin names, not numbers,
// as for the setup pin.
constexpr uint8_t kDoorPin = D2;    // door contact to GND, internal pull-up: LOW = closed
constexpr uint8_t kBuzzerPin = D3;  // active buzzer: HIGH = sound
constexpr uint8_t kServoPin = D9;   // MG90S signal

// Servo: pulse range of the MG90S and the angles calibrated on the prototype.
constexpr uint32_t kServoMinPulseUs = 500;
constexpr uint32_t kServoMaxPulseUs = 2400;
constexpr uint32_t kLockedAngle = 100;
constexpr uint32_t kReleasedAngle = 10;
// Time for the quarter turn; afterwards the signal is switched off (no humming).
constexpr uint32_t kServoMoveMs = 600;

// The door counts as closed after the contact has read closed this long without a break.
constexpr uint32_t kDoorStableMs = 500;

// Overdue loan with the door open (T-120): the yellow signal with two long beeps repeats this
// often until the door is closed.
constexpr uint32_t kOverdueWarningPeriodMs = 10000;
// After a failed automatic AUTO_END (queue full or storage error) the next try waits this
// long, so that a broken flash is not written every second.
constexpr uint32_t kAutoEndRetryMs = 60000;

// Longest command line over USB. A bundle with two backend keys and a label needs about
// 450 characters.
constexpr size_t kMaxCommandLength = 1024;

}  // namespace terminal_config
