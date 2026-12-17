# Validation and Evaluation

This chapter shows how we checked that the system meets its requirements and answers the research question.

## Test Strategy

We validated the system on four levels:

| Level | Question | Evidence |
|:----|:-------|:------|
| Component tests | Does each part work on its own? | Automated tests of backend, web app, mobile app and terminal, hardware tests |
| Security tests | Do the defences hold against the expected attacks? | Unit and integration tests that simulate each attack |
| End-to-end test | Do all parts work together on real devices? | A recorded test run with the prototype, a phone and the hosted system |
| Requirements | Is every requirement and expected result met? | The evidence of the three levels above |

: Validation levels

## Component Tests

Each part of the system has its own automated tests:

- **Backend:** booking rules, billing, emails and the audit log, against a real PostgreSQL database.
- **Web app:** every page and the API client, plus browser tests of the main booking flows.
- **Mobile app:** the shared core and, on Android, the BLE connection and the key storage.
- **Terminal:** the protocol, the clock and the records on a PC, and check-in and provisioning on the box.
- **Hardware:** every part of the box and the complete loan flow ([bring-up tests](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/bring-up-tests.md)).

The backend, the Android app and the terminal are tested against the same protocol test data from [`tools/ble-ref`](https://github.com/thomas-sartini/ble-booking-system/tree/main/tools/ble-ref), so they agreed before they met on real devices.

## Security Tests

The assignment asks for tests of the security mechanisms and of the BLE integration. Each attack of the threat model in the [BLE security](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/ble/security.md) and the [security architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/security.md) is simulated in a unit or an integration test: the test sends the input an attacker would use and checks that it is rejected. The tests cover copied and reused tickets, repeated proofs, forged tickets and receipts, a fake terminal, a clock set back, password guessing, stolen or forged tokens and access to the data of other users. They run on the code, not against the running system.

## End-to-End Test

The end-to-end test runs the most demanding scenario on real devices: a user forgets to check out, and the next user arrives. It covers check-in, check-out, the automatic end of a loan, the upload of another user's receipt and the invoices. The test was run with the prototype box, the hosted backend and web app, and an Android phone. The same steps are repeated with an iPhone. The [test record](https://github.com/thomas-sartini/ble-booking-system/blob/main/terminal/firmware/booking_terminal/tests/e2e-auto-end/README.md) contains the terminal log, screenshots and photos.

<!-- Author: Fill in the iOS results and the date of the iOS run. -->

| # | Step | Expected result | Android | iOS |
|:-|:--------|:----------|:--|:--|
| 1 | User A checks in | The latch opens and the booking is checked in | Pass | **TBD** |
| 2 | User A leaves the door open after the booking end | No signal during the 15 minutes of grace | Pass | **TBD** |
| 3 | 15 minutes after the booking end | The box warns with a yellow LED and beeps | Pass | **TBD** |
| 4 | User B checks in while the door is open | Refused, the latch does not move | Pass | **TBD** |
| 5 | The door is closed | The terminal ends loan A by itself and locks the latch | Pass | **TBD** |
| 6 | User B checks in again | Accepted, the app uploads the receipt of loan A | Pass | **TBD** |
| 7 | The admin opens booking A | Completed at the time the terminal ended it, marked for the admin | Pass | **TBD** |
| 8 | User B checks out | The latch locks and booking B is completed | Pass | **TBD** |
| 9 | Both invoices are created | One invoice per booking, based on the recorded use | Pass | **TBD** |
| 10 | The box is switched off and on | The latch stays locked and no event is repeated | Pass | **TBD** |

: End-to-end test

All steps passed on Android. Booking A was billed until the terminal ended the loan, without the fee for a missing check-out, and no receipt was lost or counted twice. Cases that take more than a day are covered by the backend integration tests.

## Requirements Validation

Each [requirement](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/requirements.md) is verified by at least one component test, a security test or the end-to-end test. Of the 40 requirements, 35 are met and 5 are only partly met:

| Requirement | What is missing | Reason |
|:----|:------|:------|
| FR-03.04: resource information in the app (Optional) | The app shows the bookings and the resource information needed at the terminal, but not the full resource details | The app is the key at the terminal. Resources are browsed and booked in the web app. |
| FR-04.03: extend a booking | A booking can be extended only until 10 minutes before its start, not during use | The terminal learns the booking end from the ticket, before check-in. An extension during use would not reach the offline terminal, which ends the loan by itself after the original end. |
| FR-07.01: emails | No email is sent when a booking is extended | <!-- Author: confirm the reason. --> Not finished within the project time. |
| FR-07.03: audit log | Sign-in, sign-out and failed sign-ins, and the creation and cancellation of a booking by its owner, are not recorded | <!-- Author: confirm the reason. --> Not finished within the project time. |
| NFR-01.05: data access and secrets | A phone receives the signed receipts of other users during synchronization, and a modified app could read their IDs and times. Invitation and password reset emails contain token links. | The offline terminal can send its receipts only through the next phone. The receipts contain no names. The email links are the only way to deliver an invitation or a reset, and each link works only once and expires. |

: Requirements that are only partly met

All [expected results](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/expected-results.md) agreed with the stakeholders are achieved, except the following:

| Expected result | Status | Reason |
|:------|:---|:------|
| ER-17: audit trail | In progress | FR-07.03 is only partly met |
| ER-18: email notifications | In progress | FR-07.01 is only partly met |
| ER-19, ER-20, ER-22: documentation | In progress | <!-- Author: update before the submission. --> The technical documentation and this report are not finished yet |

: Expected results that are not yet achieved

\newpage

## Evaluation

The research question asked how a user's identity can be linked to a reservation and the actual use of a resource. Our answer is a chain of signatures: the device key belongs to the user, the ticket binds the booking to this key, and the receipt of the terminal records the use.

1. **Copied or repeated messages.** A ticket works only with the device key, and a proof only for one fresh challenge. The security tests confirm this, but only on the code. Relay attacks are not prevented, because this needs a secure distance measurement that the prototype does not have.
2. **Reliable start and end times.** The terminal takes the times from its own clock and stores them before the latch moves, also when a check-out is forgotten. Nobody can change these times, but the backend receives them only when the next phone uploads the receipt.
3. **Invoices from the recorded usage.** The backend creates exactly one invoice per booking from the times in the receipts. The billing tests and the end-to-end test confirm this. Cases that take more than a day were tested only with a simulated clock.

The record-keeping is not complete, because the audit log does not record sign-ins and the bookings of users (FR-07.03). The end-to-end test ran once per platform, with one terminal and one phone, and there was no test with real users and no load test. The results therefore show that the concept works for a prototype, not that the system is ready for operation.
