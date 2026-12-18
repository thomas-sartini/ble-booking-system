# End-to-End Tests

This document describes the end-to-end tests of the BLE Booking System. Component tests check each part on its own. End-to-end tests check that the parts work together.

| Test | Parts | How it runs |
|---|---|---|
| [Automatic end of an overdue loan](#automatic-end-of-an-overdue-loan) | Door terminal, mobile app, backend, web app | Manually on real devices, once with Android and once with iOS |
| [Web booking flows](#web-booking-flows) | Web app, backend, database | Automatically with Playwright, against a running backend |

How each part is tested on its own is described in the architecture documents of the [backend](backend.md), the [web app](web.md), the [mobile app](mobile.md) and the [terminal](terminal.md).

## Automatic End of an Overdue Loan

This test shows that the door terminal ends a forgotten loan by itself and that the signed `AUTO_END` receipt reaches the backend through the app. It is run with the same steps once with the Android app and once with the iOS app.

The screenshots, photos and serial logs of both runs are stored in [`assets/end-to-end/auto-end`](assets/end-to-end/auto-end). The files of the iOS run start with `ios-`.

### Steps

Booking A is the forgotten loan, booking B the next user.

| # | Step | Expected |
|---|---|---|
| 1 | Check in booking A with the app | Latch released, receipt uploaded |
| 2 | Open the door and leave it open after the end of booking A | No signal during the 15 minutes of grace |
| 3 | Wait until the end of booking A + 15 min | Warning every 10 s: yellow LED, two long beeps |
| 4 | Book booking B and check in while the door is open | Refused, latch does not move |
| 5 | Close the door | `AUTO_END`, latch locks, warning stops |
| 6 | Check in booking B again | Accepted. The app uploads the `AUTO_END` receipt |
| 7 | Backend: booking A | Completed, actual end = `AUTO_END` time, conflict «Auto end» |
| 8 | Check out booking B with the door closed | Latch locks, booking completed |
| 9 | Invoices | One invoice per booking, no missing check-out fee |
| 10 | Power off the box for 10 s and on again | Latch stays locked, no new `AUTO_END`, no warning |

### Android Run

| Item | Value |
|---|---|
| Date | 16 December 2026, 18:00–19:32 |
| Terminal | Prototype box, firmware commit `b3a4d7d` (normal build), terminal 4 |
| Backend and web app | Live deployment |
| App | Android app, one phone |
| Resource | Nintendo Game Boy (resource 5), CHF 1.00 per hour |
| Bookings | A = booking 43 (18:32–19:02), B = booking 44 |
| Tester | Julian Hoffer |

**Setup.** The box was flashed with the normal build of this commit and provisioned as a new terminal 4 for resource 5 ([terminals](assets/end-to-end/auto-end/00-terminals-before.png) and [resources](assets/end-to-end/auto-end/00-resources-before.png) before the test). A serial log of the terminal was recorded during the whole run ([`serial-log.txt`](assets/end-to-end/auto-end/serial-log.txt)). Times in the log are the times of the test laptop. A first run with the old terminal 3 was stopped, see [First run](#first-run-terminal-3).

| # | Observed | Result |
|---|---|---|
| 1 | 18:32:50 `CHECK_IN booking 43, event 1: latch released`. Web: «Checked in» ([03](assets/end-to-end/auto-end/03-booking43-checked-in.png)) | Pass |
| 2 | No log entry until 19:17 | Pass |
| 3 | 19:17:02 `Booking 43 is overdue and the door is open: warning until it is closed`. Yellow LED ([06](assets/end-to-end/auto-end/06-box-warning-yellow-led.jpg)) | Pass |
| 4 | Booking 44 booked as a walk-in. 19:19:48 and 19:20:01 `Rejected: DOOR_OPEN`. App: «The door is still open» ([07a](assets/end-to-end/auto-end/07a-app-booking44-before-checkin.jpg), [07b](assets/end-to-end/auto-end/07b-app-booking44-rejected-door-open.jpg)) | Pass |
| 5 | 19:20:45 `Overdue warning stopped`, `AUTO_END booking 43, event 2: latch locks`, 19:20:46 `Latch locked` | Pass |
| 6 | 19:21:26 `CHECK_IN booking 44, event 3: latch released` | Pass |
| 7 | «Completed, Ended by terminal», 18:32–19:20 ([10](assets/end-to-end/auto-end/10-bookings-43-completed-44.png)). Conflict «Auto end», terminal 4, event 2 ([11](assets/end-to-end/auto-end/11-receipt-conflicts-auto-end.png)) | Pass |
| 8 | 19:24:09 `CHECK_OUT booking 44, event 4: latch locked`. Web: «Completed, Checked out» ([12](assets/end-to-end/auto-end/12-bookings-44-completed.png)) | Pass |
| 9 | Booking 43: 30 min usage + 30 min overtime = CHF 1.25 ([13](assets/end-to-end/auto-end/13-invoice-booking43.png)). Booking 44: CHF 0.25 ([13](assets/end-to-end/auto-end/13-invoice-booking44.png)) | Pass |
| 10 | `lastEvent` 4, `ack` 4, `unacked` 0, clock `TRUSTED`. Latch locked, green LED ([log](assets/end-to-end/auto-end/serial-log-restart.txt)) | Pass |

Booking 43 is billed until the `AUTO_END` time. The 18 minutes after the booking end are rounded up to 30 minutes of overtime at factor 1.5. The fee for a missing check-out (CHF 50) is not charged, because the terminal ended the loan.

The status after the restart shows `ack` 4: the backend has acknowledged all four events, so no receipt was lost or uploaded twice.

### iOS Run

| Item | Value |
|---|---|
| Date | 18 December 2026, 18:00–18:52 |
| Terminal | Prototype box, normal build (firmware 0.1.0), terminal 4 |
| Backend and web app | Live deployment |
| App | iOS app, one iPhone |
| Resource | Nintendo Game Boy (resource 5), CHF 1.00 per hour |
| Bookings | A = booking 52 (17:59–18:29), B = booking 53 (18:46–19:16), booked with a second account |
| Tester | Thomas Sartini |

**Setup.** The same box as in the Android run was used without new provisioning ([terminals](assets/end-to-end/auto-end/ios-00-terminals-before.png) and [resources](assets/end-to-end/auto-end/ios-00-resources-before.png)). On 17 December, the terminal reported `provisioned` true, terminal 4, resource 5, `lastEvent` 10, `ack` 10, `unacked` 0, clock `TRUSTED` and `setupMode` false. The development command `testState` was answered with `UNKNOWN_COMMAND`, so the box ran the normal build. Booking 51 was checked in and out on the same day, after this check. No serial log was recorded during the iOS run.

| # | Observed | Result |
|---|---|---|
| 1 | 18:00 check-in of booking 52. Web: «Checked in», actual use from 18:00 ([03](assets/end-to-end/auto-end/ios-03-booking-a-checked-in.png)) | Pass |
| 2 | No signal between the end of booking 52 (18:29) and 18:44 | Pass |
| 3 | From about 18:44 yellow LED and two long beeps every 10 s | Pass |
| 4 | Booking 53 booked for 18:46–19:16. 18:47 check-in refused. App: «The door is still open. Close it and try again.» ([07a](assets/end-to-end/auto-end/ios-07a-app-booking-b-before-checkin.png), [07b](assets/end-to-end/auto-end/ios-07b-app-booking-b-rejected-door-open.png)) | Pass |
| 5 | 18:47 door closed: warning stopped, latch locked, `AUTO_END` of booking 52, event 14 (see step 7) | Pass |
| 6 | 18:49 check-in of booking 53 accepted. The backend received the `AUTO_END` receipt at 18:49 (see step 7) | Pass |
| 7 | Booking 52: «Completed, Ended by terminal», 18:00–18:47 ([10](assets/end-to-end/auto-end/ios-10-bookings-a-completed-b.png)). Conflict «Auto end», terminal 4, event 14, received 18:49 ([11](assets/end-to-end/auto-end/ios-11-receipt-conflicts-auto-end.png)) | Pass |
| 8 | Booking 53: «Completed, Checked out», 18:49–18:52 ([12](assets/end-to-end/auto-end/ios-12-bookings-b-completed.png)) | Pass |
| 9 | Booking 52: 30 min usage + 30 min overtime = CHF 1.25 ([13](assets/end-to-end/auto-end/ios-13-invoice-booking-a.png)). Booking 53: 15 min usage = CHF 0.25 ([13](assets/end-to-end/auto-end/ios-13-invoice-booking-b.png)) | Pass |
| 10 | Latch stayed locked, green LED, no beep ([photo](assets/end-to-end/auto-end/ios-17-box-after-restart.jpg)). `lastEvent` 16, `ack` 16, `unacked` 0, clock `TRUSTED` ([status](assets/end-to-end/auto-end/ios-16-status-after-restart.png), [15](assets/end-to-end/auto-end/ios-15-terminals-after.png)) | Pass |

Booking 52 is billed until the `AUTO_END` time. The 18 minutes after the booking end are rounded up to 30 minutes of overtime at factor 1.5. The fee for a missing check-out (CHF 50) is not charged, because the terminal ended the loan. The result is the same as in the Android run.

The status after the restart shows `lastEvent` 16 and `ack` 16: the backend has acknowledged all events, so no receipt was lost or uploaded twice.

### Not Tested Live

- **Late `AUTO_END` after `MISSING_CHECKOUT`** and **duplicate uploads**: a live run would need more than 24 hours. Both are covered by the backend integration tests in `ReceiptApplicationIT` (`endAfterMissingCheckoutIsALateCheckout`, `aDuplicateUploadChangesNothing`).
- **Door closed during the whole overdue phase, lock abort and restart during an overdue loan**: covered on the box by [`access_check.py`](../../terminal/firmware/booking_terminal/tests/access_check.py).

### First Run (Terminal 3)

The first Android run at 18:00 used terminal 3 (booking 41). The check-in worked at the box, but the backend rejected the receipt with `EVENT_CONFLICT` ([01](assets/end-to-end/auto-end/01-run1-audit-event-conflict.png)): it already stored an event 1 of terminal 3 from an earlier test, and the terminal records had been erased since then by `access_check.py`. The backend behaved as designed. The box was therefore provisioned again as terminal 4, and the run was repeated. Booking 41 was closed as a no-show ([13](assets/end-to-end/auto-end/13-invoice-booking41-no-show.png)). Log: [`serial-log-run1-aborted.txt`](assets/end-to-end/auto-end/serial-log-run1-aborted.txt).

### Observations

- In the Android run, one connection failed at 18:29 with `TLS handshake failed (-0x7780)`: the phone ended the handshake, most likely because the app still had the key of the removed terminal 3. After reloading the terminal in the app, the check-in at 18:32 worked.
- On the terminals page, «Last event» and «Last sync» stay empty for terminal 4 ([15](assets/end-to-end/auto-end/15-terminals-after.png)), although the backend acknowledged all events. At the time of this run the backend did not fill these fields; this was fixed afterwards (commit `84927b0`).

## Web Booking Flows

These tests drive the web app in a real browser against a running backend and its database. They cover browsing resources, booking, cancelling, booking conflicts and session handling for the user stories US-02.01 to US-02.03. The tests are in [`web/e2e`](../../web/e2e).

### Tests

| Test | What it checks |
|---|---|
| Student: browse, book, see it, cancel | Login through the real form. The catalog hides staff-only and inactive resources. Type filter and search. Details page with price and opening hours. Booking with the confirm dialog and the price from the server. The booking appears under *Upcoming*, can be cancelled, moves to *Past* as *Cancelled*, and its slots are free again. Sign-out clears the session. |
| Student: staff-only resource | Opening a staff-only resource by URL shows "This resource or booking is not available." |
| Student: booking of another user | The API answers `404` for a booking that belongs to someone else. |
| Staff: book the 3D Printer Lab | Staff sees the staff-only resource and can book it. |
| Conflict | A student and a staff member select the same slots. Staff confirms first. The student gets "Someone just booked this time. Please choose another slot.", the grid reloads with the slots as *Booked*, and the student has no booking. |
| Session: refresh | With an invalid access token and a valid refresh token, the page loads without a login screen. The app calls `POST /auth/refresh` exactly once and stores the new tokens. |
| Session: invalid refresh | With an invalid access token and an invalid refresh token, the session is cleared and the user lands on the login page. |

### How the Tests Behave

- They use the demo users `student@example.com` and `staff@example.com` and the demo resources of the backend's dev profile.
- They look for free slots through the API in the next 7 days, starting tomorrow. Each test uses its own resource or time range.
- Every booking that a test creates is cancelled at the end, also when the test fails. Cancelled bookings stay in the database as *Cancelled*.
- Only one test logs in through the login form. The others put a session from `POST /auth/login` into the browser storage, as the app does after login.
- An expired access token is simulated with a token that has an invalid signature. The backend answers both in the same way.
- Traces are kept only for failed tests. They contain the login password, so `test-results/` and `playwright-report/` are ignored by git and must not be shared.

### Run the Tests

1. Start the database and the backend with the dev profile, as described in the [local setup](../local-setup.md#2-database-email-and-backend).
2. In `web/`, install once: `npm ci` and `npx playwright install chromium`.
3. Run `npm run e2e`. The tests start the web app on port 5173 themselves. With `E2E_SCREENSHOTS=1 npm run e2e`, they also save screenshots of the main screens in `docs/architecture/assets/end-to-end/web/`. The login form is never captured.

The password of the demo users is read from `DEV_USER_PASSWORD` in the environment, or from the `.env` file in the repository root (another file can be set with `E2E_ENV_FILE`). The tests never print or store it.

The tests run one after the other, because they share one database. They are not part of `npm test` and do not run in the GitHub pipeline, because they need a running backend with a database.

### Limitations

- Only Chromium is tested.
- Emails are not checked.
- No end-to-end test deactivates a user; the message for a deactivated account is covered only by a component test.
- Limits that the web app enforces itself, such as the maximum of 4 hours, are covered by component tests.
- The tests assume the demo data of the dev profile and must not run in parallel with other users of the same database.
