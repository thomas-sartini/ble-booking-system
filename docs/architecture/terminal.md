# Terminal Architecture

The door terminal guards one compartment of a lending box. It checks check-in and check-out
requests from the mobile app over Bluetooth Low Energy (BLE), records every event as a signed
receipt and moves the latch. It works without a network connection.

This document gives the overall picture of the firmware. Related documents:

- [BLE protocol](../specs/ble/protocol.md) and [terminal discovery](../specs/ble/advertising-and-discovery.md):
  messages and flows between app and terminal, and how the app finds the terminal
- [BLE security](../specs/ble/security.md) and [recovery and sync](../specs/ble/recovery-and-sync.md):
  keys, protections, failure cases and receipt synchronization
- [Hardware](../hardware/assembly.md): parts, wiring and enclosure
- [Code documentation](../../terminal/CODE-DOCUMENTATION.md): every module in detail, for
  developers who change the code
- [Firmware README](../../terminal/firmware/booking_terminal/README.md): build, flash, provision
  and test
- [Terminal limits](../../terminal/CODE-DOCUMENTATION.md#19-known-limits) and
  [security limits](../specs/ble/security.md#known-limits): known limits of the terminal and of
  its security

## Platform

| Part | Choice |
|---|---|
| Board | Arduino Nano ESP32 (ESP32-S3), Arduino core for ESP32 |
| BLE | NimBLE-Arduino 2.6.0, with L2CAP connection-oriented channels |
| TLS and cryptography | mbedTLS 2.28 of the board package (TLS 1.2, ECDSA P-256) |
| Messages | ArduinoJson |
| Storage | LittleFS on the flash for the records, NVS for keys and configuration |
| Hardware | MG90S servo as latch, reed contact for the door, on-board RGB LED, active buzzer, DS3231 real-time clock |

Why this stack was chosen is described in [firmware stack](../hardware/firmware-stack.md).

## Modules

The firmware is written in C++11 and split into small modules, grouped by layer. The sketch
`booking_terminal.ino` only wires them together.

```mermaid
flowchart LR
    link["ble<br/>radio, advertising,<br/>L2CAP channel"]
    session["session<br/>TLS, framing,<br/>time limits"]
    protocol["protocol<br/>message order,<br/>ticket and proof"]
    access["access<br/>records, latch,<br/>feedback"]
    device["device<br/>servo, door, LED,<br/>buzzer, clock, NVS"]
    setup["setup<br/>USB commands,<br/>provisioning"]

    link --> session --> protocol --> access --> device
    setup --> device
```

An arrow points from a group to the group it calls. Calls never go the other way (see the
design rules below). The `crypto` group is used by several groups and is left out of the
diagram.

| Group | Modules | Responsibility |
|---|---|---|
| `ble` | `ble_link` | Advertising, the GATT characteristic with the channel number (PSM), the L2CAP channel |
| `session` | `ble_session`, `tls_server`, `tls_certificate`, `json_records` | One connection: TLS handshake, message framing, `HELLO`, time limits, rate limit |
| `protocol` | `request_handler`, `authorization`, `jws`, `terminal_update` | Message order after `HELLO`, ticket checks, challenge and proof, verification of terminal updates |
| `access` | `access_control`, `ledger`, `flash_store` | Records (loan, events, receipts, operation log), latch and feedback rules |
| `crypto` | `p256`, `hardware_random`, `b64u` | SHA-256, ECDSA P-256, hardware random numbers, base64url |
| `device` | `box_hardware`, `terminal_clock`, `clock_policy`, `terminal_store` | Servo, door contact, LED, buzzer, clock and its trust rules, NVS |
| `setup` | `usb_setup`, `provisioning_bundle` | Setup mode and the USB commands |

Three design rules hold for all modules:

- **Lower layers do not call higher ones.** They call hooks, structs of function pointers that
  the sketch fills in at start-up. The protocol code therefore contains no hardware access and
  can be tested on a PC.
- **One task, no locks.** NimBLE runs its callbacks in its own task, but they only put events and
  received bytes into queues. Everything else runs in the Arduino `loop()`.
- **Nothing waits.** Servo, LED, buzzer and all time limits are state machines driven by the
  loop, so BLE connections and the latch rules continue while a signal plays.

## Interfaces

| Interface | Content |
|---|---|
| BLE | Advertises the Booking Service UUID and a label. One read-only characteristic gives the channel number (PSM `0x0080`). The app opens an L2CAP channel, then TLS 1.2. Inside TLS, each message is one JSON object, framed as in RFC 7464. |
| USB (serial, 115200 baud) | One JSON command per line: `status` always; `keygen`, `provision` and `factoryReset` only in setup mode. |
| Hardware | Servo on D9, door contact on D2, buzzer on D3, setup jumper on D4, clock on I²C, on-board RGB LED. Details in [hardware wiring](../hardware/assembly.md#wiring). |

There is no connection to the backend. Signed terminal updates and receipts travel through the
app.

## Main Flows

### Start-up

At boot the terminal reads the setup jumper. **Setup mode** (jumper D4 to GND) only starts the
radio, which the hardware random number generator needs, shows a steady blue LED and waits for
USB commands. Nothing is advertised.

In **normal mode** the terminal loads its configuration, identity key and TLS certificate from
NVS, mounts the records on LittleFS, decides whether the clock can be trusted, sets the latch
according to the records and starts advertising with its label. If any part is missing, it
reports the error over USB and stays without BLE.

### Check-in and check-out

```mermaid
sequenceDiagram
    participant App
    participant Session as session + protocol
    participant Access as access
    App->>Session: L2CAP channel, TLS, HELLO
    App->>Session: AUTH_REQ (ticket or booking ID)
    Session->>Access: preflight: known operation? loan? capacity?
    Session-->>App: CHALLENGE
    App->>Session: PROOF (signed with the device key)
    Session->>Access: execute
    Access->>Access: one atomic write: event, receipt, loan
    Access->>Access: then move the latch, feedback
    Access-->>Session: receipt
    Session-->>App: RESULT
    App->>Session: SYNC (pending receipts), UPDATE (acknowledgement)
```

A check-in needs a ticket signed by the backend and releases the latch for the whole loan. A
check-out needs only the booking ID and the same device key, checks that the door is closed and
locks the latch. A repeated request with the same operation ID returns the saved receipt and
does not move the latch. The messages and checks are defined in the
[BLE protocol](../specs/ble/protocol.md).

### Automatic end of an overdue loan

Once a second the loop checks whether the active loan is overdue: trusted clock and booking end
plus 15 minutes passed. With the door closed, the terminal writes a signed `AUTO_END` event and
locks the latch. With the door open, the loan stays active, the door-open signal repeats every
10 seconds and new check-ins are refused until the door is closed. If the write fails, the next
try follows after 60 seconds. No phone is needed for this.

## Local Storage

| Data | Where | Written |
|---|---|---|
| Identity key, TLS certificate, configuration (terminal and resource ID, backend keys, label) | NVS | At provisioning |
| Last seen time, last accepted update, acknowledgement | NVS | Every 60 s, with every event and with every update |
| Loan, events with receipts, operation log, used ticket IDs | LittleFS, folder `/ledger` | With every event, atomically |
| TLS session, challenge | RAM | Deleted at disconnect |

An event file is never changed. A commit writes the new event files first and the `state` file
last, each through a temporary file that is renamed in one step. The `state` file is the commit
point: after a power loss the terminal has either the old or the new records, never a mix. The
latch moves only after this write.

## Restart Recovery

The terminal keeps no state that matters only in memory. After a power loss or a reset:

- **Records.** Unfinished temporary and event files are deleted; the last complete `state` file
  counts.
- **Latch.** An active loan releases the latch; without a loan the latch locks, after the door
  has been closed.
- **Clock.** The clock stays trusted only if the DS3231 kept running and is not behind the last
  seen time. Otherwise check-ins are refused until the terminal is provisioned again.
- **Overdue loan.** The warning is not stored; it is computed again from loan, clock and door.
  An `AUTO_END` is never written twice, because the same write removes the loan.
- **Interrupted request.** If the terminal stored an event but the answer did not reach the
  app, the app asks again with `QUERY` and gets the saved receipt.

## Operation

**Provisioning.** A new terminal is set up over USB in setup mode: it creates its identity key,
the admin registers it in the web app and loads the returned provisioning bundle. The steps are
in the [firmware README](../../terminal/firmware/booking_terminal/README.md#setup-mode-and-provisioning).

**Feedback.**

| Situation | LED | Buzzer |
|---|---|---|
| Waiting | green blink every 5 s | – |
| Check-in, check-out or repeated request successful | green 3 s | 1 short |
| Request rejected | red 2 s | 3 short |
| Door open at check-out, or opened while locking | yellow 3 s | 2 long |
| Overdue loan, door open | yellow 3 s every 10 s | 2 long, repeated |
| Clock untrusted, records unreadable or storage almost full | yellow blink every 5 s | – |
| Setup mode | steady blue | – |

**Maintenance.** `status` shows the IDs, the clock state and the number of receipts not yet
acknowledged. A `factoryReset` in setup mode erases records, keys and configuration; it should
only be done when no receipts are pending.

**Builds.** The normal build is used on the box. Two development builds exist only for tests:
`CHECKIN_FIXTURE_DEV` adds USB test commands that can open the latch, and `SETUP_MODE_DEV`
enters setup mode without the jumper. Neither may stay on a box in use.

## Testing

| Level | What | How |
|---|---|---|
| Host tests | All modules without hardware access: cryptography, clock rules, TLS, framing, authorization, ledger, full request flows inside TLS | `tests/run_host_tests.py` compiles them on a PC and checks them against the shared [test vectors](../../tools/ble-ref/ble-test-vectors.json) |
| Terminal checks | Provisioning, check-in, rejections, check-out, automatic end, lock abort and restart on the real box | `tests/provision_check.py` and `tests/access_check.py` over USB, with the development build |
| Hardware bring-up | LED, buzzer, door contact, clock, servo and the loan flow without BLE | Sketches T1 to T6 in `terminal/firmware/hardware_tests`, see [bring-up tests](../hardware/bring-up-tests.md) |

Check-in and check-out were also tested end to end with the Android app, the iOS app and the
backend. The recorded test runs are described in [end-to-end tests](end-to-end-tests.md#automatic-end-of-an-overdue-loan).
