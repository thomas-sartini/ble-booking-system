# Outlook

## Reflection on the Project

The research question asked how a user's identity can be linked to a reservation and to the actual use of a resource, with security and traceable records. The prototype contains all parts of this process: booking, invoices and administration in the web app and the backend, check-in and check-out with the Android app (the iOS app does not support them yet, see below), and a door terminal that works without a network connection. Chapter 6 shows which parts were verified and how far they were tested together.

<!-- TODO: Check this chapter against Chapter 6 once it is written (verified parts, open problems, next steps). -->

The design answers the three sub-questions as follows:

- **Copied or repeated messages:** a ticket is signed by the backend and valid only for a short time and for one booking, one terminal and one phone. At the terminal, the phone also has to sign a random challenge with its device key, inside an encrypted connection. A copied ticket is therefore useless on another phone, and a recorded exchange cannot simply be replayed.
- **Start and end of use:** the terminal records every check-in and check-out as a signed receipt and saves it before it moves the latch. The phone carries the receipts to the backend, which applies each receipt only once, even if it is uploaded twice.
- **Invoice:** when the receipt of a check-out completes a booking, the backend calculates the price and creates the PDF invoice.

Three lessons stand out:

- **A written protocol with shared test data pays off.** The BLE protocol and its test vectors allowed the backend, the app and the terminal to be developed in parallel and checked against the same messages.
- **Libraries have to be checked against the complete protocol early.** The terminal had to change its BLE library late in the project, because the library that came with the board package does not support the L2CAP channels that the final protocol uses.
- **A hardware design only proves itself on the built object.** On the real box the door contact had to be moved before it detected the closed door reliably, and the latch guide had to be removed because it touched the closing hook.

## Remaining Requirements and Open Problems

The following points were open when this report was written:

- **iOS app:** the iOS app does not yet have the device key and the BLE connection, so check-in and check-out work only with the Android app.
- **Receipts of other users:** a phone that has proved its own check-in or check-out receives all receipts that the terminal has not yet delivered, including those of other users, and forwards them to the backend. The receipts contain no names or email addresses, but their identifiers and times can still be linked to a person. This was accepted for the prototype; a production system should encrypt these receipts for the backend.
- **Forgotten check-out:** the terminal ends a forgotten loan by itself 15 minutes after the booking ends, and it warns with light and sound while the door is still open. The end-to-end test with the app and the backend is still open.
- **Platform security of the terminal:** flash encryption and Secure Boot are not enabled. Someone with physical access to the board could read its keys or install other firmware. Both are switched on with one-time fuses and cannot be undone, so they were left off while the firmware still changes often.
- **TLS profile:** the TLS library of the board package does not support TLS 1.3, so the terminal and the apps use a TLS 1.2 profile of the protocol.
- **Reliability of the terminal:** in rare cases the BLE library can block the terminal until it is reset. This happens when the phone stops accepting data while the terminal is sending, because the library then waits without a time limit, even after the connection is lost.
- **Hardware limits:** the terminal does not know whether the device is in the box: a check-out only needs the door to be closed. It also cannot detect whether the latch really sits in the hook, and it cannot tell a broken door-contact wire from an open door. The wooden box is a demonstrator, not a protection against theft.

<!-- TODO: Ask Thomas before the submission how far the iOS app is. If it supports check-in and check-out by then, update the iOS point here, the reflection and the first next step. -->

<!-- TODO: If the automatic end of forgotten loans is not merged into main before the submission, describe it as planned instead of done. If the end-to-end test is done, remove its sentence. -->

The iOS connection should come first, because it decides whether the prototype meets the BLE requirements on both platforms.

## Possible Improvements

- **Terminal security:** enable flash encryption and Secure Boot once the firmware is stable, and move to a newer version of the board package and TLS 1.3 as soon as its libraries support the protocol.
- **Device detection:** an NFC reader in the holder of the device and an NFC tag fixed to the device would let the terminal check that the right device is back in the box before it accepts a check-out. The same reader would show when the device is actually taken out.
- **Latch and door monitoring:** a second sensor at the latch would show whether it is really locked. A supervised door contact could tell an open door from a broken wire.
- **Automated hardware tests:** the bring-up tests run by hand over the Serial Monitor. A test setup that drives the terminal over BLE and checks the latch would make changes to the firmware safer.

## Future Extensions

- Identification by QR code or NFC as an alternative to BLE, and multi-factor authentication, as suggested in the assignment.
- A dashboard with usage and booking statistics.
- A real lending station instead of single boxes. Today each terminal serves exactly one resource. One terminal could control a whole wall of compartments, and several such stations per location could be managed from the same backend.
- Online payment of the invoices instead of manually updating the payment status.

## Next Steps

<!-- TODO: Check the next steps against the evaluation in Chapter 6 once it is written. If the iOS app or the end-to-end test of the forgotten check-out is done before the submission, remove the matching step. -->

The following steps would bring the prototype to a state in which it can be tried out by real users:

1. **Complete the iOS app.** Add the device key, the BLE connection and the check-in and check-out screens, so that both platforms offer the same functions. Users of both apps should also be able to request a password reset.
2. **Verify the forgotten check-out end to end.** A booking whose user forgets the check-out should end on the terminal, reach the backend through the next phone that checks in or out at the same terminal, and be completed and invoiced like a normal check-out.
3. **Run the box for several days.** The long-run test checks whether the clock stays correct and how long the backup cell keeps it running without power. It also shows whether the rare blocking of the BLE library occurs in daily use.
4. **Finish the test report.** The functional and security test cases, as well as the audit trail and the email notifications, are only partly verified. A complete test report shows which requirements are met.
5. **Run a short pilot.** One box with a few real users would show whether the process works without staff on site, before more boxes or a larger lending station are built.
