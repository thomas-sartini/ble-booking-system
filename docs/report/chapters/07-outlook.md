# Outlook

This chapter looks back on the project and ahead. It describes what we learned, the limits of the prototype as it was submitted, and how the project could be continued.

<!-- TODO: Check that Chapter 6 answers the three sub-questions of the research question. If not, add a short answer there, not here. -->

## Reflection

### Challenges and Lessons Learned

- **Test the riskiest assumption early, on real devices.** The secure channel between the phone and the terminal was redesigned at the beginning of December, when standard TLS over an L2CAP channel replaced our own encryption (see Chapter 3). This change affected the backend, the app and the terminal at the same time, and several planned tasks became obsolete. Only then did we find that the BLE library of the board package does not support L2CAP channels and that its TLS library does not support TLS 1.3. If we had built a small prototype of the riskiest part first, we would have found these limits weeks earlier.
- **Plan integration as its own piece of work.** Each component was tested on its own and worked. The first test of the app together with the terminal still failed: the phone connected, but the secure channel was never opened. Finding the cause across two devices, two code bases and two people was slow. It was solved when the app and the terminal were debugged together at the same place. Integration needs time in the plan and all devices in one place.
- **Update the specification before the code.** The automatic end of a forgotten loan was specified and implemented at the same time. Both were done, but they differed in details, such as the light and sound signals, and had to be aligned afterwards. When the specification changes first, the implementation can simply follow it.
- **A hardware design only proves itself on the built object.** On the real box, the door contact had to be moved before it detected the closed door reliably. The latch guide had to be removed because it touched the closing hook. Neither problem was visible in the drawings.

### Trade-offs

- **Offline terminal.** The terminal needs no network, so it can stand anywhere and the hardware stays simple. In return, the backend learns about a check-in or check-out late, and a phone that is blocked in the backend can still use a ticket it already has until the ticket expires, because the terminal cannot ask the backend.
- **The smartphone as the key.** Users need no card and no extra device. In return, the system depends on the BLE support of two mobile platforms and of the terminal board. This connection cost more integration time than any other part.
- **Security and effort.** We used standard protocols instead of our own cryptography, and checked every message against a shared reference. Where the full solution would have cost too much for a prototype, we accepted known weak points, such as TLS 1.2 instead of TLS 1.3 and no protection against relay attacks.

## Limitations of the Final Prototype

The submitted prototype supports the whole process with the Android and the iOS app. It has the following limits:

- **The box does not know what is inside.** A check-out only needs the device key and a closed door. The terminal cannot tell whether the device was returned, whether the latch really sits in the hook, or whether the door contact wire is broken. The wooden box is a demonstrator and does not protect against theft.
- **The terminal is not protected against physical access.** Secure Boot and flash encryption are not enabled, so someone with the board in hand could read its key or install other firmware. Both are switched on with one-time fuses that cannot be undone, so they were left off while the firmware still changed.
- **Receipts arrive late.** A receipt reaches the backend only with the next phone that connects to the same terminal. If no receipt arrives within 24 hours after the booking end, the backend completes the booking as a missing check-out and charges a fee. A receipt that arrives later is kept as a conflict for the admin.
- **Phones carry receipts of other users.** The receipts contain no names, but their identifiers and times could still be linked to a person.
- **The BLE library can block the terminal.** In rare cases, when the phone stops reading while the terminal is sending, the terminal waits until it is reset.

<!-- TODO: Before the submission, check that the automatic end of forgotten loans is merged into main and whether the end-to-end test with the app and the backend is done. If not, say so here. -->

## Possible Improvements

- **Know the state of the box.** Because the terminal cannot check the box itself, a missing device or a failed sensor is only noticed by the next user. For a real lending service, the terminal should detect this itself. NFC tags on the devices are one possible approach.
- **See the terminals from the backend.** Today, a terminal reports problems only with its LED and buzzer. An admin does not see a terminal with a wrong clock, a full memory or a failed sensor until a user complains.
- **Test the hardware automatically.** The hardware tests are run by hand. Automated tests that drive the terminal over BLE and check the latch would make changes to the firmware safer.

## Continuing the Project

The next questions are whether the system also works in daily use and at a larger scale:

- **Run a pilot.** A few boxes, used by real students and staff for several weeks, would show how reliable the terminal is over time, how long its clock stays correct without power, and whether users manage check-in and check-out without help.
- **From single boxes to lending stations.** Today, each terminal controls one compartment with one resource. One terminal could control a whole wall of compartments, and several such stations per location could be managed from the same backend.
- **Add the optional features.** The assignment lists a QR code as another way to identify users, multi-factor authentication and a statistics dashboard. Online payment of the invoices would also make the process complete without staff.
- **Prepare the operation.** Before a university could use the system, it would have to decide who maintains the boxes, who handles conflicts and missing devices, and how the data protection requirements are met.
