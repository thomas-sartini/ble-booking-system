// box_hardware.h
//
// The latch servo, the door contact and the feedback (RGB LED, buzzer) of the box
// (docs/verification/terminal-hardware-prototype.md, docs/api/ble-protocol.md section 10.7).
// Nothing here blocks: every module is driven by update() from loop(). The decisions when
// to move the latch are in access_control.cpp.

#pragma once

#include <stdint.h>

namespace latch {

enum class Position { kUnknown, kLocked, kReleased };

void begin();
// Starts a move to the position. The servo gets its signal for terminal_config::kServoMoveMs
// and is then switched off. A new command during a move takes over at once.
void lock(uint32_t nowMs);
void release(uint32_t nowMs);
void update(uint32_t nowMs);

// The last commanded position, and whether the servo is still moving there.
Position target();
bool moving();

}  // namespace latch

namespace door {

void begin();
void update(uint32_t nowMs);
// Closed: the contact has read closed for terminal_config::kDoorStableMs without a break.
bool closed();
// The contact reads open right now (no debouncing: used to abort a lock at once).
bool openNow();

}  // namespace door

namespace feedback {

// Normal mode only; setup mode keeps its steady blue LED.
void begin();
// Signals of section 10.7. A new signal replaces the one that is running.
void success(uint32_t nowMs);   // green 3 s, 1 short beep
void rejected(uint32_t nowMs);  // red 2 s, 3 short beeps
void doorOpen(uint32_t nowMs);  // yellow 3 s, 2 long beeps
// Between signals: a short blink every 5 s, yellow with `warning`, green otherwise.
void update(uint32_t nowMs, bool warning);

}  // namespace feedback
