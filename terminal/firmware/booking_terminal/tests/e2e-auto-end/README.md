# End-to-End Test: Automatic End of an Overdue Loan

This test shows that the door terminal ends a forgotten loan by itself and that the signed
`AUTO_END` receipt reaches the backend through the app.

| Item | Value |
|---|---|
| Date | 16 December 2026, 18:00–19:32 |
| Terminal | Prototype box, firmware commit `b3a4d7d` (normal build), terminal 4 |
| Backend and web app | Live deployment |
| App | Android app, one phone |
| Resource | Nintendo Game Boy (resource 5), CHF 1.00 per hour |
| Tester | Julian Hoffer |

## Setup

The box was flashed with the normal build of this commit and provisioned as a new terminal 4 for
resource 5 ([terminals](00-terminals-before.png) and [resources](00-resources-before.png) before
the test). A serial log of the terminal was recorded during the whole run
([`serial-log.txt`](serial-log.txt)). Times in the log are the times of the test laptop.

A first run with the old terminal 3 was stopped, see [First run](#first-run-terminal-3).

## Steps and Results

Booking 43 (18:32–19:02) is the forgotten loan, booking 44 the next user.

| # | Step | Expected | Observed | Result |
|---|---|---|---|---|
| 1 | Check in booking 43 with the app | Latch released, receipt uploaded | 18:32:50 `CHECK_IN booking 43, event 1: latch released`; web: «Checked in» ([03](03-booking43-checked-in.png)) | Pass |
| 2 | Open the door and leave it open after the booking end (19:02) | No signal during the 15 minutes of grace | No log entry until 19:17 | Pass |
| 3 | Wait until booking end + 15 min | Warning every 10 s: yellow LED, two long beeps | 19:17:02 `Booking 43 is overdue and the door is open: warning until it is closed`; yellow LED ([06](06-box-warning-yellow-led.jpg)) | Pass |
| 4 | Book booking 44 (walk-in) and check in while the door is open | Refused, latch does not move | 19:19:48 and 19:20:01 `Rejected: DOOR_OPEN`; app: «The door is still open» ([07a](07a-app-booking44-before-checkin.jpg), [07b](07b-app-booking44-rejected-door-open.jpg)) | Pass |
| 5 | Close the door | `AUTO_END`, latch locks, warning stops | 19:20:45 `Overdue warning stopped`, `AUTO_END booking 43, event 2: latch locks`, 19:20:46 `Latch locked` | Pass |
| 6 | Check in booking 44 again | Accepted; the app uploads the `AUTO_END` receipt | 19:21:26 `CHECK_IN booking 44, event 3: latch released` | Pass |
| 7 | Backend: booking 43 | Completed, actual end = `AUTO_END` time, conflict «Auto end» | «Completed, Ended by terminal», 18:32–19:20 ([10](10-bookings-43-completed-44.png)); conflict «Auto end», terminal 4, event 2 ([11](11-receipt-conflicts-auto-end.png)) | Pass |
| 8 | Check out booking 44 with the door closed | Latch locks, booking completed | 19:24:09 `CHECK_OUT booking 44, event 4: latch locked`; web: «Completed, Checked out» ([12](12-bookings-44-completed.png)) | Pass |
| 9 | Invoices | One invoice per booking, no missing check-out fee | Booking 43: 30 min usage + 30 min overtime = CHF 1.25 ([13](13-invoice-booking43.png)); booking 44: CHF 0.25 ([13](13-invoice-booking44.png)) | Pass |
| 10 | Power off the box for 10 s and on again | Latch stays locked, no new `AUTO_END`, no warning | `lastEvent` 4, `ack` 4, `unacked` 0, clock `TRUSTED`; latch locked, green LED ([log](serial-log-restart.txt)) | Pass |

Booking 43 is billed until the `AUTO_END` time. The 18 minutes after the booking end are rounded
up to 30 minutes of overtime at factor 1.5. The fee for a missing check-out (CHF 50) is not
charged, because the terminal ended the loan.

The status after the restart shows `ack` 4: the backend has acknowledged all four events, so no
receipt was lost or uploaded twice.

## Not Tested Live

- **Late `AUTO_END` after `MISSING_CHECKOUT`** and **duplicate uploads**: a live run would need
  more than 24 hours. Both are covered by the backend integration tests in `ReceiptApplicationIT`
  (`endAfterMissingCheckoutIsALateCheckout`, `aDuplicateUploadChangesNothing`).
- **Door closed during the whole overdue phase, lock abort and restart during an overdue loan**:
  covered on the box by [`access_check.py`](../access_check.py).
- **iOS app**: the app only uses its normal check-in, `SYNC` and upload, which were already
  tested with iOS.

## First Run (Terminal 3)

The first run at 18:00 used terminal 3 (booking 41). The check-in worked at the box, but the
backend rejected the receipt with `EVENT_CONFLICT` ([01](01-run1-audit-event-conflict.png)): it
already stored an event 1 of terminal 3 from an earlier test, and the terminal records had been
erased since then by `access_check.py`. The backend behaved as designed. The box was therefore
provisioned again as terminal 4, and the run was repeated. Booking 41 was closed as a no-show
([13](13-invoice-booking41-no-show.png)). Log: [`serial-log-run1-aborted.txt`](serial-log-run1-aborted.txt).

## Observations

- At 18:29 one connection failed with `TLS handshake failed (-0x7780)`: the phone ended the
  handshake, most likely because the app still had the key of the removed terminal 3. After
  reloading the terminal in the app, the check-in at 18:32 worked.
- On the terminals page, «Last event» and «Last sync» stay empty for terminal 4
  ([15](15-terminals-after.png)), although the backend acknowledged all events. The backend
  does not fill these fields yet (`TerminalService.toDto`). This is not part of this test.
