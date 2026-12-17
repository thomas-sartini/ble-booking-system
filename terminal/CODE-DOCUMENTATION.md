# Terminal firmware: code documentation

This document explains how the firmware of the BLE Booking terminal is built and how it works.
It is for developers who change the code. How to build, flash, provision and test the terminal
is in [README.md](README.md) and in the
[firmware README](firmware/booking_terminal/README.md).

The binding specification is the [BLE Access Protocol, contract v4](../docs/specs/ble/protocol.md).
Section numbers in this document (for example "§10.3") and in the code comments refer to it.

## Contents

1. [Overview](#1-overview)
2. [Source layout](#2-source-layout)
3. [Architecture](#3-architecture)
4. [Start-up](#4-start-up)
5. [The main loop](#5-the-main-loop)
6. [BLE link](#6-ble-link)
7. [Session: TLS and message framing](#7-session-tls-and-message-framing)
8. [Requests after HELLO](#8-requests-after-hello)
9. [Authorization: ticket, challenge and proof](#9-authorization-ticket-challenge-and-proof)
10. [Records (ledger)](#10-records-ledger)
11. [Access control: latch, door and feedback](#11-access-control-latch-door-and-feedback)
12. [Clock](#12-clock)
13. [Persistent storage](#13-persistent-storage)
14. [Setup mode and provisioning](#14-setup-mode-and-provisioning)
15. [Cryptography](#15-cryptography)
16. [Build switches](#16-build-switches)
17. [Host tests](#17-host-tests)
18. [Coding conventions](#18-coding-conventions)
19. [Known limits](#19-known-limits)

## 1. Overview

The terminal is an **Arduino Nano ESP32** (ESP32-S3) inside a lending box. It guards one
resource: a servo moves a latch, a reed contact reports whether the door is closed, and an RGB
LED and a buzzer give feedback. A DS3231 clock keeps the time.

A phone with the mobile app opens the box like this:

```
Phone (app)                                        Terminal
    |  scan for the Booking Service UUID              |  advertising
    |------------- BLE connection ------------------->|
    |  read LE_PSM characteristic (0x0080)            |
    |------------- L2CAP channel on PSM 0x0080 ------>|
    |============= TLS 1.2 handshake ================>|  certificate of the identity key
    |  HELLO {v:4}                                    |
    |<------------ HELLO_ACK {tid, rid} --------------|
    |  UPDATE (optional, backend-signed)              |
    |<------------ UPDATE_RESULT ---------------------|
    |  AUTH_REQ {op, act, ticket | bid}               |  ticket and records checked
    |<------------ CHALLENGE {c} ---------------------|  32 random bytes
    |  PROOF {op, sig}                                |  signature with the device key
    |                                                 |  atomic write, then latch
    |<------------ RESULT {receipt} ------------------|  signed receipt
    |  SYNC                                           |
    |<------------ SYNC_RESULT {receipts} ------------|  up to 3 pending receipts
```

There are three actions (`act`):

| Action | Needs | Effect |
|---|---|---|
| `CHECK_IN` | a backend-signed ticket and a proof with the device key named in the ticket | starts a loan, writes a signed receipt, releases the latch |
| `CHECK_OUT` | the booking ID and a proof with the device key of the active loan | ends the loan, writes a signed receipt, locks the latch |
| `QUERY` | the operation ID and a proof with the device key saved with that operation | returns the saved receipt of an earlier operation, changes nothing |

The terminal works offline. The backend reaches it only through the phones: phones carry signed
`UPDATE` messages to the terminal (time and acknowledgement of receipts) and carry signed
receipts back (`SYNC`).

## 2. Source layout

```
terminal/firmware/booking_terminal/
  booking_terminal.ino     setup() and loop(): wires the modules together
  src/
    config/                constants only
      ble_config.h           UUIDs, PSM, advertising, TX power, link settings, diagnostics switch
      terminal_config.h      firmware version, pins, servo angles, door debounce
    ble/                   the radio (NimBLE)
      ble_link               advertising, GATT service with the LE_PSM characteristic, L2CAP server
      ble_uuid               UUID text <-> 16 bytes
    session/               one connection, from the channel to HELLO_ACK
      ble_session            session state machine, time limits, rate limit
      tls_server             TLS 1.2 server over the channel (mbedTLS)
      tls_certificate        self-signed X.509 certificate of the identity key
      json_records           RFC 7464 framing: 0x1E + JSON + 0x0A
    protocol/              the messages after HELLO_ACK
      request_handler        message order: UPDATE, AUTH_REQ, CHALLENGE, PROOF, RESULT, SYNC
      authorization          ticket checks, challenge, proof verification
      jws                    verification of backend-signed JWS (ES256)
      terminal_update        verification of the signed terminal UPDATE
    access/                the records and what follows from them
      access_control         executes authenticated requests, drives latch and feedback
      ledger                 loan, events, signed receipts, operation log, used tickets
      flash_store            the ledger files on LittleFS, written atomically
    crypto/
      p256                   SHA-256, P-256 key pairs, ECDSA sign and verify (mbedTLS)
      hardware_random        the ESP32 hardware RNG
      b64u                   strict base64url without padding
    device/                hardware and persistent data
      box_hardware           latch servo, door contact, LED, buzzer (non-blocking)
      terminal_clock         DS3231, trust state, lastSeenTime
      clock_policy           clock rules without hardware access
      terminal_store         identity key, certificate, configuration, update state in NVS
    setup/
      usb_setup              setup mode and the USB commands status, keygen, provision, factoryReset
      provisioning_bundle    rules for the provisioning bundle and the label
  tests/                   host tests and on-device check scripts

terminal/firmware/hardware_tests/
  T1_LED ... T6_Loan_Flow  bring-up sketches for the box hardware (no BLE)
```

The Arduino build compiles every `.cpp` file under `src/` recursively. Modules include each
other with relative paths (`#include "../crypto/p256.h"`).

**Host-portable modules.** Most modules use neither Arduino nor ESP-IDF APIs, only the C++
standard library, ArduinoJson and mbedTLS. They are compiled and tested on a PC (see
[Host tests](#17-host-tests)): `ble_uuid`, `b64u`, `p256`, `provisioning_bundle`,
`tls_certificate`, `tls_server`, `json_records`, `ble_session`, `jws`, `terminal_update`,
`clock_policy`, `authorization`, `request_handler` and `ledger`. The others touch hardware:
`ble_link`, `hardware_random`, `box_hardware`, `terminal_clock`, `terminal_store`,
`flash_store`, `access_control` and `usb_setup`.

## 3. Architecture

### Layers

```
                       booking_terminal.ino  (wiring only)
                                  |
   ble_link  ->  ble_session  ->  request_handler  ->  authorization  ->  access_control
   (radio)       (TLS, HELLO,     (message order)      (ticket, proof)    (records, latch)
                  time limits)                                                  |
                                                                      ledger -> flash_store
                                                                      box_hardware
                                                                      terminal_clock
```

Each layer knows only the layer below it. The lower layers never call into the higher ones
directly: they call **hooks**, structs of function pointers that `booking_terminal.ino` fills in
at start-up. Examples:

- `ble_session::Hooks` (`send`, `disconnect`, `log`): the session sends ciphertext without
  knowing NimBLE.
- `authorization::Hooks` (`clock`, `random`, `knownOperation`, `preflightCheckIn`,
  `preflightCheckOut`, `preflightQuery`): the authorization asks the records without knowing
  LittleFS.
- `request_handler::Hooks` (`checkIn`, `checkOut`, `query`, `rejected`, `applyUpdate`, `sync`):
  the handler executes requests without knowing the latch.

This keeps the protocol code free of hardware, which is what makes the host tests possible: the
tests fill in the same hooks with fakes or with a ledger on an in-memory store.

### Threads

NimBLE runs its callbacks in its own FreeRTOS task. These callbacks never touch the session:
they only put link events and received bytes into queues (`ble_link`). Everything else runs in
the Arduino `loop()` task, so the protocol code needs no locks.

### Non-blocking

Nothing in the loop waits. The servo, the LED and the buzzer are state machines driven by
`update(nowMs)`. Time limits are checked by comparing `millis()` values. The only blocking call
is the write on the L2CAP channel (see [Known limits](#19-known-limits)).

## 4. Start-up

`setup()` in `booking_terminal.ino`:

1. **Setup input.** `usb_setup::readSetupInput()` reads D4 first. A jumper from D4 to GND
   selects setup mode. (A development build with `SETUP_MODE_DEV` skips the jumper.)
2. **Serial.** 115200 baud; waits up to 2 s for a Serial Monitor so that the first log lines are
   not lost.
3. **Storage and clock.** `terminal_store::begin()` opens NVS, `terminal_clock::begin()` finds the
   DS3231 and decides whether the time is trusted (see [Clock](#12-clock)).
4. **USB commands.** `usb_setup::begin(setupMode)` prepares the command parser and, in setup
   mode, the steady blue LED.
5. **Setup mode** starts only the radio (`ble_link::beginRadio`), because the hardware RNG gives
   true random numbers only while the radio is on (§4). Nothing is advertised. `setup()` ends
   here.
6. **Normal mode.** `beginTerminal()`:
   - `loadIdentity()` loads the configuration, the identity key and the TLS certificate from NVS
     and starts the TLS server with them. Any missing or mismatching part prints a specific
     `[setup] ERROR: ...` line and the terminal runs without BLE.
   - It starts the session, the authorization and the request handler and assigns all their
     hooks.
   - `access_control::begin()` starts latch, door and feedback, mounts LittleFS, opens the
     ledger, restores the acknowledged event number and moves the latch as the records require.
     The private key in the local `identity` is wiped afterwards; the access module keeps the
     copy it needs for signing receipts.
   - `ble_link::begin()` starts advertising with the provisioned label.

`bleAccess` is true only when all of this succeeded. Without it the loop still runs the USB
commands, the clock and the latch rules, but no phone can connect.

## 5. The main loop

```cpp
void loop() {
  usb_setup::update();             // USB commands, one JSON line at a time
  terminal_clock::update();        // stores lastSeenTime every 60 s while TRUSTED
  access_control::update(millis()); // door debounce, servo, pending lock, LED/buzzer
  if (bleAccess) {
    ble_link::printDiagnostics();   // only when ble_config::kLinkDiagnostics is on
    serviceLink();                  // link events and bytes -> session
    session.update(millis());       // time limits of the session
    requestHandler.update(session, millis()); // challenge timeout
    if (session.state() == ble_session::State::kIdle) ble_link::start(); // advertise again
  }
  delay(1);
}
```

`serviceLink()` first hands over all queued link events (connected, channel opened, channel
closed, disconnected) and then the received bytes. The order matters: the bytes of a channel
always follow its "channel opened" event. If the receive queue overflowed, the session is
closed, because a TLS stream with missing bytes cannot be repaired.

Advertising restarts only once the session is back in `kIdle`, so a new phone never meets a
half-closed session.

## 6. BLE link

`ble_link` (NimBLE-Arduino 2.6.0) owns the radio.

- **Advertising.** The firmware builds the advertising bytes itself: flags and the 128-bit
  Booking Service UUID in the advertising data, the label as Complete Local Name in the Scan
  Response. Interval 152.5 ms, TX power −24 dBm (the lowest level). If the TX power cannot be
  set, the terminal does not advertise at all, so it is never visible at a higher power than
  decided.
- **GATT.** One primary service (the Booking Service UUID) with one read-only characteristic,
  LE_PSM, value `80 00` (PSM `0x0080`, little endian). The L2CAP server is created before the
  GATT service, so the PSM is published only when the channel listener is ready.
- **L2CAP channel.** LE credit-based channel on PSM `0x0080`, SDU MTU 512, no pairing, one
  channel per connection. NimBLE builds channels only with
  `CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1`; `ble_link.cpp` stops the build with an error if it is
  missing.
- **Connection parameters.** After connecting, the terminal asks for a 7.5–15 ms interval and
  251-byte link-layer packets. The phone decides.
- **Queues.** Callbacks queue events and up to 4 KB of received bytes. `poll()`, `read()` and
  `overflowed()` hand them to the loop. `write()` sends on the channel.
- **Diagnostics.** With `ble_config::kLinkDiagnostics` the link also records the NimBLE events
  with timestamps in a small queue (32 entries) that `printDiagnostics()` prints from the loop
  as `[ble-diag]` lines. It never prints message contents. Set the switch to `false` to silence
  it.

## 7. Session: TLS and message framing

`ble_session::Session` is the state machine of one connection (§10.1). It owns the TLS server
and the message framing and hands each complete message after `HELLO_ACK` to the request
handler.

```
 kIdle --connected--> kAwaitChannel --channel opened--> kTlsHandshake --handshake done--> kAwaitHello
   ^                                                                                         |
   |                                                                       HELLO v=4 -> HELLO_ACK
   |                                                                                         v
   +---- disconnected (any state) <---- kClosing <---- ERROR sent ---------------------- kReady
```

| State | Limit | What happens |
|---|---|---|
| `kAwaitChannel` | 10 s | The phone must open the L2CAP channel. A second channel ends the connection. |
| `kTlsHandshake` | 10 s | A fresh full handshake. Any TLS failure ends the connection without an application answer. |
| `kAwaitHello` | 5 s | `HELLO` with `v` 4 → `HELLO_ACK` with `tid` and `rid`. Another `v` → `ERROR UNSUPPORTED_VERSION`; anything else → `ERROR BAD_MESSAGE`. |
| `kReady` | 15 s idle | Every message goes to the request handler. |
| `kClosing` | 2 s | After an `ERROR` the terminal sends `close_notify`, ignores further input and disconnects. |
| (all) | 60 s | Total connection time. |

**TLS** (`tls_server`, mbedTLS 2.28 of the board package). TLS 1.2 only, one cipher suite
(`TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256`, `secp256r1`), Extended Master Secret required,
no renegotiation, no compression, no session tickets or resumption, no client certificate. The
server presents the self-signed certificate of the identity key; the app pins the terminal
public key it got from the backend. mbedTLS 2.28 has no TLS 1.3 server and no RFC 9266
exporter, so the proof uses the mode `NO_EXPORTER` (§8.3). The server works on byte buffers:
the session feeds it ciphertext from the channel and gets ciphertext to send back through the
`send` hook.

**Framing** (`json_records`, §7.3). Every message is `0x1E` + compact UTF-8 JSON + `0x0A`, body
at most 2048 bytes. A malformed record (no `0x1E` at the start, CR, a second `0x1E`, an empty or
too long body, invalid UTF-8), a body that is not a JSON object with a string `t`, or a message
still incomplete 2 s after its `0x1E` ends the connection at once, without an answer.

**Rate limit.** Five errors of the kinds `TICKET_*`, `PROOF_INVALID`, `BAD_MESSAGE` or
`NOT_AUTHENTICATED` within 60 s block the terminal for 60 s: it still completes TLS and
`HELLO`, then answers the first message with `ERROR RATE_LIMITED`. The count lives in RAM only.

**Cleanup.** The TLS context, the receive buffers and the request handler's state are wiped on
disconnect and after an `ERROR`.

## 8. Requests after HELLO

`request_handler::Handler` keeps the protocol stages inside the session state `kReady` (§9.1,
§10.1):

| Stage | Message | Answer | Next stage |
|---|---|---|---|
| `kReady` | `UPDATE` (only once) | `UPDATE_RESULT` `APPLIED` or `IGNORED` | `kReady` |
| | `AUTH_REQ` `CHECK_IN`, `CHECK_OUT` or `QUERY` | `CHALLENGE`, or `ERROR` | `kAwaitProof` |
| | `SYNC` | `ERROR NOT_AUTHENTICATED` | closing |
| | anything else | `ERROR BAD_MESSAGE` | closing |
| `kAwaitProof` | `PROOF`, valid | `RESULT` | `kAuthorizedSync` |
| | `PROOF`, valid, but `STORAGE_FULL` | `ERROR STORAGE_FULL` (session stays open) | `kAuthorizedSync` |
| | `PROOF`, invalid or other error | `ERROR <code>` | closing |
| | no `PROOF` within 10 s | `ERROR CHALLENGE_EXPIRED` | closing |
| | `SYNC` / anything else | `ERROR NOT_AUTHENTICATED` / `BAD_MESSAGE` | closing |
| `kAuthorizedSync` | `SYNC` | `SYNC_RESULT` with up to 3 receipts | `kAuthorizedSync` |
| | `UPDATE` | `UPDATE_RESULT` | `kAuthorizedSync` |
| | anything else (a second `AUTH_REQ` or `PROOF`) | `ERROR BAD_MESSAGE` | closing |

- There is **one `AUTH_REQ` per connection**. A new action needs a new connection.
- Every `ERROR` ends the session (disconnect after 2 s), except `STORAGE_FULL` after a valid
  proof, which keeps it open so that the phone can carry receipts away (§9.7).
- A request rejected after `AUTH_REQ` is signalled on the box through the `rejected` hook
  (red, or yellow for `DOOR_OPEN`).
- `RESULT` carries only the receipt of this operation. An `AUTO_END` receipt written in the same
  commit stays in the queue for `SYNC` (§9.5).
- `execute()` dispatches the authenticated request to the `checkIn`, `checkOut` or `query` hook.

## 9. Authorization: ticket, challenge and proof

`authorization::Authorization` turns an `AUTH_REQ` and a `PROOF` into an authenticated request.

### AUTH_REQ

`op` must be a lowercase UUID and `act` one of the three actions, otherwise `BAD_MESSAGE`.

**CHECK_IN** (`requestCheckIn`) verifies the ticket (§10.2). The first failure wins:

| Step | Check | Error |
|---|---|---|
| 1 | JWS: `alg` ES256, `typ` `bk-ticket+jwt`, known `kid`, valid signature; every claim present with the right type; `jti` a lowercase UUID | `TICKET_INVALID` |
| 2 | `act` is `CHECK_IN` | `TICKET_INVALID` |
| 3 | `tid` and `rid` are this terminal's | `WRONG_TERMINAL` |
| 4 | the clock is `TRUSTED` | `TIME_UNTRUSTED` |
| 5 | `nbf − 30 ≤ now ≤ exp + 30` | `TICKET_NOT_YET_VALID`, `TICKET_EXPIRED` |
| 6 | `dpk` is a valid P-256 point | `TICKET_INVALID` |

A **known `op`** is a retry (§9.3): steps 4 and 5 are skipped, so a phone whose first attempt
was committed can still get its receipt after the ticket expired. Then the `preflightCheckIn`
hook asks the records whether the `op` conflicts with a saved operation (`OP_CONFLICT`).

**CHECK_OUT** (`requestCheckOut`) needs an integer `bid` and no ticket. The records give the
proof key: the device key of the active loan, or of the saved operation on a retry. No active
loan for this `bid` → `NO_ACTIVE_LOAN`.

**QUERY** (`requestQuery`) needs only the `op`. The records give the saved booking ID and device
key. Unknown `op` → `NOT_FOUND`.

On success the terminal sends `CHALLENGE` with 32 random bytes from the hardware RNG
(base64url). The challenge is valid for 10 s and only in this connection.

### PROOF

The `PROOF` must carry the same `op` and a 64-byte signature (`BAD_MESSAGE` otherwise). The
signature is verified over the proof string (§4):

```
BLEBK4|PROOF|-|<challenge>|<op>|<act>|<bid>|<tid>|<rid>|<jti or ->
```

`-` in the third field is the channel binding of the mode `NO_EXPORTER`. The key is the ticket's
`dpk` for `CHECK_IN`, the loan's or operation's key for `CHECK_OUT`, and the operation's key for
`QUERY`. A wrong signature → `PROOF_INVALID`. The challenge is used up by every `PROOF`, valid
or not.

## 10. Records (ledger)

`ledger::Ledger` holds everything the terminal must remember about loans (§3.4, §9.6,
§10.3–§10.5). It knows nothing about the hardware: it reads and writes through the
`ledger::Store` interface, which `FlashStore` implements on LittleFS and the tests implement in
memory.

### Files

All files are in the folder `/ledger` on LittleFS (data partition `ffat`):

| File | Content |
|---|---|
| `state` | format version, newest event number, active loan (`bid`, `dkid`, `dpk`, `op`, `start`, `end`), used ticket IDs with their `exp`, operation log (`op`, event number, action, `bid`, related event, `dkid`) |
| `e<n>` | event `n`: the signed receipt and the device public key; never changed |

### Atomic commit

`FlashStore::writeAtomic` writes a temp file, flushes it, calls `fsync` and renames it over the
old file. A commit writes the event files first and the `state` file last: **the `state` file is
the commit point**. At start-up `Ledger::begin` deletes temp files and event files newer than the
newest event in `state`. A power loss therefore leaves either the old or the new records, never a
mix.

### Receipts

Each event gets a receipt signed with the terminal identity key (ECDSA P-256, deterministic
nonces per RFC 6979) over:

```
BLEBK1|RCPT|<tid>|<rid>|<en>|<op or ->|<act>|<bid>|<dkid>|<jti or ->|<ts>|<tq>
```

`dkid` is the base64url of the first 16 bytes of SHA-256 over the device public key. `tq` is
the time quality: `T` with a trusted clock, `U` otherwise.

### CHECK_IN

| When | Check | Error |
|---|---|---|
| before the challenge | the ticket checks of the authorization (section 9), including clock and time window for a new `op` | `TICKET_*`, `TIME_UNTRUSTED`, … |
| before the challenge | known `op` with another action, `bid` or device key | `OP_CONFLICT` |
| after the proof | known `op`: send the saved receipt again, no new event, latch not moved | – |
| after the proof | clock not trusted, or `now` outside `nbf − 30 … exp + 30` (checked again) | `TIME_UNTRUSTED`, `TICKET_NOT_YET_VALID`, `TICKET_EXPIRED` |
| after the proof | 190 or more unacknowledged events | `STORAGE_FULL` |
| after the proof | `jti` already used | `TICKET_USED` |
| after the proof | `bid` checked in here before | `ALREADY_STARTED` |
| after the proof | an active loan that is not overdue | `RESOURCE_IN_USE` |
| after the proof | an overdue loan and the door is not closed | `DOOR_OPEN` |

The checks after the proof run in this order, as §10.3 step 2 requires: idempotency lookup,
ticket time and clock, capacity, then the other local conditions. Capacity comes before
`TICKET_USED` and the loan checks, so a full queue always answers `STORAGE_FULL` and the phone
can drain it with `SYNC`.

A loan is **overdue** when the clock is trusted and `now > bend + 900` (§10.4). A check-in over
an overdue loan first writes an `AUTO_END` event for the old loan, then the `CHECK_IN`, both in
the same commit. Usually the terminal has ended the loan on its own before (below).

### AUTO_END without a check-in

`commitAutoEnd()` ends an overdue loan without any request. The terminal calls it once a second
(section 11). It does nothing without an overdue loan, so an untrusted clock never ends a loan.
Otherwise the queue must have room (fewer than 200 unacknowledged events, `STORAGE_FULL`) and the
door must be closed (`DOOR_OPEN`). Then it signs one `AUTO_END` receipt (`op = -`, `jti = -`,
`bid` and `dkid` of the loan, `ts = now`) and writes the event file and the state without the
loan, like a check-out. The `AUTO_END` has no entry in the operation log; its receipt waits in
the queue for `SYNC`. After a power loss between the two writes the event file is deleted at the
next start and the loan is still active, so the same `AUTO_END` is written again later, never
twice.

### CHECK_OUT

| Check | Error |
|---|---|
| known `op` with another action, `bid` or device key | `OP_CONFLICT` |
| known `op`: send the saved receipt again | – |
| the active loan is this `bid` and was started with this device key | `NO_ACTIVE_LOAN` |
| 200 or more unacknowledged events | `STORAGE_FULL` |
| the door is closed | `DOOR_OPEN` |

An untrusted clock does not prevent a check-out; the receipt then has `tq = U`.

### Queue, acknowledgement and pruning

The events that the backend has not acknowledged yet form the **queue**. A `CHECK_IN` is refused
from 190 unacknowledged events on, a `CHECK_OUT` from 200, so that running loans can always be
ended. `pendingReceipts(ack)` returns the oldest up to three receipts after `ack` that fit in
one 2048-byte message (`SYNC_RESULT`).

A verified `UPDATE` moves the acknowledged event number forward. `prune()` then keeps all
unacknowledged operations plus the newest 200, keeps used ticket IDs until `exp + 10 min` (at
least the newest 64), and deletes event files nothing refers to any more.

### Public interface

| Group | Functions |
|---|---|
| Start | `begin(store, identity)`, `ready()`, `erase()` |
| Before the challenge | `findOperation`, `preflightCheckIn`, `preflightCheckOut`, `preflightQuery` |
| After a valid proof | `commitCheckIn`, `commitCheckOut`, `queryResult`, `savedResult` |
| Without a request | `overdue`, `commitAutoEnd` |
| Upload to the backend | `pendingReceipts`, `unacknowledged`, `prune` |
| State | `loan()`, `lastEvent()` |

## 11. Access control: latch, door and feedback

`access_control` connects the ledger to the hardware. It is the only module that decides when
the latch moves.

### Rules

- **Commit first, move second.** The latch moves only after the records were written. A failed
  write answers `STORAGE_ERROR` and nothing moves.
- **Check-in** releases the latch. It stays released during the loan; closing the door does not
  lock it.
- **Check-out** locks the latch (the ledger has already checked that the door is closed).
- **A retry** of a committed operation only gets its saved receipt; the latch does not move.
- **No loan** means the latch should be locked. `pendingLock` stays set until it is: the loop
  locks as soon as the door has read closed for 500 ms.
- **Door opened while locking:** the latch goes back to released at once (it would otherwise
  stand in the way of the hook), yellow feedback, and `pendingLock` makes the box lock again
  once the door is closed.
- **Overdue loan:** once a second the loop checks whether the loan is overdue. With the door open
  the loan stays active, the `DOOR_OPEN` signal repeats every 10 s and the idle blink is yellow.
  Once the door has read closed for 500 ms the warning stops, the ledger commits the `AUTO_END`
  and `pendingLock` locks the latch. If the commit fails (`STORAGE_FULL`, `STORAGE_ERROR`) the
  latch stays released and the next try follows after 60 s.
- **Start-up:** an active loan releases the latch. Without a loan an open door is released first,
  so that it can be closed, and then locked.
- After every committed event `lastSeenTime` is stored (§10.5).

### Box hardware

`box_hardware` contains three small non-blocking modules:

| Module | Behaviour |
|---|---|
| `latch` | `lock()` / `release()` attach the servo (pulses 500–2400 µs), set 100° or 10°, and switch the signal off after 600 ms. A new command during a move takes over at once. There is no position feedback. |
| `door` | D2 with internal pull-up, LOW = closed. `closed()` is true after 500 ms of closed readings without a break; `openNow()` is the raw reading, used to abort a lock at once. A broken wire reads as open. |
| `feedback` | The signals of §10.7, below. A new signal replaces the running one. |

| Situation | LED | Buzzer |
|---|---|---|
| Success (check-in, check-out, retry) | green 3 s | 1 short |
| Rejection | red 2 s | 3 short |
| `DOOR_OPEN`, door opened while locking | yellow 3 s | 2 long |
| Overdue loan, door open | yellow 3 s, repeated every 10 s | 2 long, repeated |
| Idle | green blink every 5 s | – |
| Clock untrusted, records unreadable, 190+ unacknowledged events, or an overdue loan with the door open | yellow blink every 5 s | – |
| Setup mode | steady blue | – |

### Updates and sync

`applyVerifiedUpdate()` is called with an `UPDATE` whose signature, type and terminal ID were
already checked by `terminal_update`. It ignores the whole update if it is older than the last
accepted one or if its `ack` is negative or beyond the newest event (§10.6). Otherwise it applies
the time (`terminal_clock::applyVerifiedTime`), stores `iat` and `ack` in NVS **before** pruning,
and then prunes the records.

`sync()` builds the next `SYNC_RESULT` from the records.

### USB status

`usb_setup` reports `lastEvent()`, `acknowledgedEvent()` and `unacknowledgedEvents()` in the
`status` command.

## 12. Clock

`terminal_clock` reads the DS3231; `clock_policy` holds the rules so the tests can check them
without hardware (§10.6).

- **Trust at boot.** `TRUSTED` only if the DS3231 answers, its oscillator never stopped, and it
  is not behind `lastSeenTime`. Without a stored `lastSeenTime` (never provisioned) the clock is
  `UNTRUSTED`.
- **lastSeenTime** is stored in NVS at boot, every 60 s and with every event while the clock is
  trusted. It is the rollback guard: a clock found behind it is untrusted.
- **Provisioning** sets the clock from the bundle time and makes it trusted.
- **UPDATE.** A trusted clock is moved forward to `iat` if it is behind, never backwards. An
  untrusted clock is **not** restored by an update: a signed `iat` may be replayed, so it is no
  proof of the current time. Only provisioning makes it trusted again.
- **Effect.** With an untrusted clock new check-ins are refused (`TIME_UNTRUSTED`), loans are
  never overdue, check-out and query still work, and receipts carry `tq = U`.

## 13. Persistent storage

| Data | Where | Module |
|---|---|---|
| Identity key pair | NVS `terminal` / `identity` | `terminal_store` |
| TLS certificate (DER, about 360 bytes) | NVS `terminal` / `tlsCert` | `terminal_store` |
| Configuration: `tid`, `rid`, backend keys, label | NVS `terminal` / `config` | `terminal_store` |
| `lastSeenTime` | NVS `terminal` / `lastSeen` | `terminal_store` |
| `iat` of the last accepted UPDATE and the acknowledged event | NVS `terminal` / `updateState` | `terminal_store` |
| Loan, events, receipts, operation log, used tickets | LittleFS `/ledger` | `ledger`, `flash_store` |
| TLS session, challenge, authorization for SYNC | RAM only, wiped at disconnect | `ble_session`, `authorization`, `request_handler` |

Every NVS value is one entry, which NVS writes atomically. Every save is read back and compared.
NVS and flash are **not encrypted** in the prototype (§10.8).

The upload over DFU writes only the app, never the partition table. The firmware therefore uses
the `ffat` data partition of the default partition scheme (9.4 MB) for LittleFS. With another
scheme the mount fails and every check-in is refused.

## 14. Setup mode and provisioning

Setup mode (jumper D4 to GND at boot) is the only way to give the terminal its identity (§10.9,
§15.1). The LED is steady blue and nothing is advertised.

Commands are one JSON object per line at 115200 baud; each gets one JSON line as answer. Log
lines start with `[`.

| Command | Allowed | What it does |
|---|---|---|
| `{"cmd":"status"}` | always | provisioned flag, IDs, label, event counters, clock, firmware and protocol version, certificate check |
| `{"cmd":"keygen"}` | setup mode, not provisioned | creates the identity key pair with the hardware RNG (or returns the existing public key) |
| `{"cmd":"provision","bundle":{…},"label":"…"}` | setup mode | validates the bundle (`provisioning_bundle`), sets the clock, creates and checks the TLS certificate, then stores everything |
| `{"cmd":"factoryReset","confirm":"ERASE"}` | setup mode | erases the records, then the whole NVS namespace `terminal` (key, certificate, configuration, clock and update state) |

`provision` creates and checks the certificate **before** anything is stored, so a failure leaves
the old state. The certificate (`tls_certificate`) is self-signed X.509 v3,
`CN=blebk-terminal-<tid>`, random 16-byte serial, valid from the bundle time for 3652 days,
`CA:FALSE`, key usage `digitalSignature`, extended key usage `serverAuth`, signed with
ECDSA-SHA256 by the identity key.

## 15. Cryptography

| Module | Content |
|---|---|
| `p256` | `sha256`, `generateKeyPair`, `keyPairMatches`, `isValidPublicKey`, `sign` (RFC 6979), `verify`, `wipe`. Keys are raw: private 32 bytes, public 65 bytes uncompressed, signatures 64 bytes `r‖s`. |
| `hardware_random` | `ready()` is true while the BLE controller runs; `fill()` calls `esp_fill_random`. |
| `b64u` | strict base64url without padding: rejects padding, whitespace and non-canonical trailing bits (§3.2). |
| `jws` | compact JWS with ES256: exact header, known `kid`, signature, JSON claims (§6). |
| `terminal_update` | `verifyAndParseSignedUpdate`: `typ bk-update+jwt`, own `tid`, integer `iat` and `ack`, `iat` not older than the last accepted one. Changes nothing. |

Buffers with secrets (private keys, challenges, signatures) are wiped with `p256::wipe` as soon
as they are no longer needed. No log line contains keys, tickets, challenges, proofs, signatures
or receipt contents.

## 16. Build switches

| Switch | Where | Effect |
|---|---|---|
| `CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1` | compiler flag (required) | builds NimBLE with L2CAP credit-based channels |
| `ble_config::kLinkDiagnostics` | `src/config/ble_config.h` | `true`: `[ble-diag]` lines and `t=` timestamps in the session log. Set to `false` for a quiet log. |
| `SETUP_MODE_DEV` | compiler flag, development only | setup mode without the jumper. Anyone with a USB cable can then reprovision or erase the terminal. |
| `CHECKIN_FIXTURE_DEV` | compiler flag, development only | adds the USB commands `testState`, `testErase` and `testCheckIn` (check-in with the TEST-ONLY device key). Anyone with a USB cable can then open the box. |

Never ship a build with one of the two development flags.

## 17. Host tests

`firmware/booking_terminal/tests/run_host_tests.py` compiles the host-portable modules together
with `host_tests.cpp` on a PC (`-std=gnu++11 -Wall -Wextra -Werror`) and runs it. It turns the
shared vectors of `tools/ble-ref/ble-test-vectors.json` into a generated header first.

| File | What it checks |
|---|---|
| `crypto_tests.h` | SHA-256, key generation, key pair vectors, signatures and bad signatures, public key validation |
| `clock_tests.h` | JWS and UPDATE vectors, ticket time limits, trust and correction rules |
| `tls_certificate_tests.h` | certificate structure and self-check |
| `transport_v4_tests.h` | RFC 7464 framing, TLS handshake against an mbedTLS client in small pieces, refused clients |
| `ledger_tests.h` | receipts byte for byte, retries and conflicts, every error and its order, `AUTO_END`, queue limits, damaged files, pruning, failed writes at every step |
| `authorization_tests.h` | the vector check-in, every negative ticket, time window, retries, malformed requests, proofs over wrong data, QUERY, the 10 s limit |
| `session_v4_tests.h` | `HELLO`, all session time limits, rate limit, and full request flows (check-in, sync, retry, query, check-out) inside TLS with the ledger on an in-memory store |

`provision_check.py` and `access_check.py` run on a real terminal over USB; see the firmware
README.

## 18. Coding conventions

- C++11 as used by the Arduino ESP32 core; the host tests build with `-Werror`.
- One namespace per module, named like the file (`access_control`, `ledger`, `p256`, …).
  Internal helpers sit in an anonymous namespace in the `.cpp` file.
- Constants are `constexpr` with a `k` prefix (`kDoorStableMs`). Configuration constants are in
  `src/config/`; protocol constants sit next to the code that uses them.
- Errors are returned as the protocol's error code string (`const char*`, `nullptr` = success),
  so they travel unchanged to the `ERROR` message.
- Each header starts with a comment that says what the module does and which protocol sections it
  implements. Comments explain *why*, not *what*.
- All comments and log messages are in English. Log lines start with the module tag:
  `[setup]`, `[ble-link]`, `[ble-diag]`, `[ble-session]`, `[access]`.

## 19. Known limits

- **Blocking write.** NimBLE-Arduino 2.6.0 waits without a time limit for new credits when the
  phone has used up its credits, and a disconnect does not end that wait. The terminal sends
  little (about 1 KB for the handshake, under 1 KB per answer), so this is rare, but it then
  hangs until it is reset.
- **BLE start-up failures** (stack, TX power, L2CAP server, GATT) are not retried; the terminal
  needs a reset.
- **No flash or NVS encryption** in the prototype (§10.8): whoever opens the box can read the
  identity key over USB.
- **No latch position feedback.** The servo has no sensor; the box cannot tell whether the latch
  sits in the hook.
- **No PC reference tool for v4.** Windows cannot open L2CAP channels, so the `bleak`-based
  reference tool in `tools/ble-ref` has not been ported to v4. The radio path is tested with the
  mobile app on the box and, on the host, with an mbedTLS client.
