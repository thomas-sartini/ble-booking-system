// access_control.h
//
// The access logic of the box (docs/specs/ble/protocol.md, sections 9.3 to 10.7). It owns the
// ledger on flash and connects it to the hardware: the ledger decides and records, then this
// module moves the latch and gives feedback with the LED and the buzzer.
//
// The ticket, challenge and proof checks happen before (authorization.h). This module gets
// requests that are already authenticated, plus the read-only preflight checks that the
// authorization runs before it sends the CHALLENGE.
//
// Latch rules:
// - At boot with an active loan the latch is released and stays released.
// - Without a loan the latch locks as soon as the door has been closed for 500 ms. If the
//   door opens while the latch is locking, it goes back to released at once and locks again
//   once the door is closed.
// - The latch only moves after the ledger has committed the event (section 10.3, step 5).
// - If the records cannot be read, the latch is never moved and every request is refused.
// - Overdue loan (T-120: trusted clock and now > bend + 15 min): once the door has been
//   closed for 500 ms the terminal commits an AUTO_END on its own and locks, without a phone.
//   While the door is open it keeps the loan and repeats the DOOR_OPEN signal every 10 s.
//   A new CHECK_IN gets DOOR_OPEN in the meantime.
//
// Feedback (section 10.7, box_hardware.h): green with one beep for success, red with three
// beeps for a rejection, yellow with two long beeps for DOOR_OPEN. Between signals the LED
// blinks every 5 s: yellow while the clock is UNTRUSTED, the records cannot be read, the
// upload queue is nearly full or an overdue loan waits for its door, green otherwise.

#pragma once

#include <ArduinoJson.h>
#include <stdint.h>

#include "../protocol/terminal_update.h"
#include "ledger.h"

namespace access_control {

// ---------------------------------------------------------------------------
// Start and loop
// ---------------------------------------------------------------------------

// Starts the hardware and loads the records. `identity` signs the receipts; nullptr if the
// terminal is not provisioned (then no records are loaded, the latch is not moved and every
// request is refused).
void begin(const ledger::Identity* identity);

// Door, latch, feedback and the automatic end of an overdue loan. Call on every loop().
void update(uint32_t nowMs);

// ---------------------------------------------------------------------------
// Read-only checks before the CHALLENGE (hooks of authorization.h)
// ---------------------------------------------------------------------------

// True if `op` is in the operation log (a retry, section 9.3). False without records.
bool knownOperation(const char* op);

// CHECK_IN: a known op must describe the same check-in. The ticket time was already checked
// by the authorization; it is checked again, with capacity, used ticket, loan and door,
// after a valid PROOF (checkIn()).
const char* preflightCheckIn(const ledger::CheckIn& checkIn);

// CHECK_OUT: needs the active loan of that booking, or for a known op the saved operation.
// Fills in the device key that must sign the PROOF. The clock does not matter (10.6).
const char* preflightCheckOut(ledger::CheckOut* checkOut);

// QUERY: needs a saved operation for the op. Fills in its booking and device key.
const char* preflightQuery(ledger::Query* query);

// ---------------------------------------------------------------------------
// Authenticated requests (hooks of request_handler.h)
// ---------------------------------------------------------------------------
//
// Each returns nullptr and the RESULT fields ({"receipt":...}) in `result`, or the error
// code. A rejected CHECK_IN or CHECK_OUT has already been signalled on the box.

// Commits a CHECK_IN, then releases the latch. A repeated op returns the saved receipt and
// does not move the latch.
const char* checkIn(const ledger::CheckIn& checkIn, JsonDocument* result);

// Commits a CHECK_OUT, then locks the latch. A repeated op returns the saved receipt and
// does not move the latch.
const char* checkOut(const ledger::CheckOut& checkOut, JsonDocument* result);

// The saved receipt of an earlier operation. Changes nothing.
const char* query(const ledger::Query& query, JsonDocument* result);

// Applies a backend-signed UPDATE whose signature has already been verified: sets the clock
// and the acknowledged event number, then prunes the ledger. False means IGNORED.
bool applyVerifiedUpdate(const terminal_update::Update& update);

// The next SYNC_RESULT: the oldest unacknowledged receipts. False means STORAGE_ERROR.
bool sync(JsonDocument* reply);

// Feedback for a request that was rejected before it was executed.
void signalRejection(const char* code);

// ---------------------------------------------------------------------------
// State for the USB status command and the update check
// ---------------------------------------------------------------------------

// Number of the newest event (0 before the first one, or without records).
int64_t lastEvent();
// Highest event number the backend has acknowledged (0 = none).
int64_t acknowledgedEvent();
// Events that still wait for their upload: lastEvent() - acknowledgedEvent().
int64_t unacknowledgedEvents();
// iat of the last accepted UPDATE; a new UPDATE must not be older (section 10.5).
int64_t lastAcceptedUpdateIat();

// Deletes all records (factory reset). Works in setup mode too.
bool eraseRecords();

#ifdef CHECKIN_FIXTURE_DEV
// Development build only: USB commands that run a CHECK_IN with a fixed TEST-ONLY device key,
// show the state and the next SYNC_RESULT and delete the records, for tests at the box without
// the app (README.md).
// Returns false if `cmd` is none of them.
bool handleFixtureCommand(const char* cmd, JsonObjectConst command);
#endif

}  // namespace access_control
