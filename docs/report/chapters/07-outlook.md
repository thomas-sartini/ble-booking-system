# Outlook

This chapter looks back on the project, names the limits of the submitted prototype and shows how it could be continued.

## Reflection

### Challenges and Lessons Learned

- **Test the riskiest assumption early, on real devices.** At the beginning of December, standard TLS over an L2CAP channel replaced our own encryption (see Chapter 3). Only then did we find that the BLE library of the board does not support L2CAP channels and its TLS library not TLS 1.3. An early prototype of the riskiest part would have shown these limits weeks earlier.
- **Plan integration as its own piece of work.** Each component worked on its own, but the first test of app and terminal together never opened the secure channel. Finding the cause across two devices, two code bases and two people was slow until we debugged both together in one place.
- **Update the specification before the code.** The automatic end of a forgotten loan was specified and implemented at the same time, and the details, such as the light and sound signals, had to be aligned afterwards.
- **A hardware design only proves itself on the built object.** On the real box, the door contact had to be moved and the latch guide removed. Neither problem was visible in the drawings.

### Trade-offs

- **Offline terminal.** It can stand anywhere and the hardware stays simple. In return, the backend learns late about a check-in or check-out, and a phone blocked in the backend can still use its ticket until the ticket expires.
- **The smartphone as the key.** Users need no extra device. In return, the system depends on the BLE support of two mobile platforms and the terminal board, which cost more integration time than any other part.
- **Security and effort.** We used standard protocols instead of our own cryptography and accepted known weak points where the full solution was too costly for a prototype, such as TLS 1.2 instead of TLS 1.3 and no protection against relay attacks.

## Limitations of the Final Prototype

The submitted prototype supports the whole process with the Android and the iOS app. It has the following limits:

- **The box does not know what is inside.** A check-out only needs the device key and a closed door. The terminal cannot tell whether the device was returned, whether the latch really sits in the hook, or whether the door contact wire is broken. The wooden box is a demonstrator and does not protect against theft.
- **The terminal is not protected against physical access.** Secure Boot and flash encryption are not enabled, so someone with the board in hand could read its key or install other firmware. Both use one-time fuses, so they were left off while the firmware still changed.
- **Receipts arrive late.** A receipt reaches the backend only with the next phone at the same terminal. Without one within 24 hours after the booking end, the booking is completed as a missing check-out and a fee is charged; a later receipt is kept as a conflict for the admin.
- **Phones carry receipts of other users.** The receipts contain no names, but their identifiers and times could still be linked to a person.
- **The BLE library can block the terminal.** In rare cases, when the phone stops reading while the terminal is sending, the terminal waits until it is reset.

## Possible Improvements

- **Know the state of the box.** A missing device or a failed sensor is only noticed by the next user. A real lending service should detect this itself, for example with NFC tags on the devices.
- **See the terminals from the backend.** A terminal reports problems only with its LED and buzzer. An admin does not see a wrong clock, a full memory or a failed sensor until a user complains.
- **Test the hardware automatically.** Automated tests that drive the terminal over BLE and check the latch would make firmware changes safer.

## Continuing the Project

The next questions are whether the system also works in daily use and at a larger scale:

- **Run a pilot.** A few boxes, used by real students and staff for several weeks, would show how reliable the terminal is over time, how long its clock stays correct without power, and whether users manage check-in and check-out without help.
- **From single boxes to lending stations.** Today, each terminal controls one compartment with one resource. One terminal could control a whole wall of compartments, and several such stations per location could be managed from the same backend.
- **Add the optional features.** The assignment lists a QR code as another way to identify users, multi-factor authentication and a statistics dashboard. Online payment of the invoices would also make the process complete without staff.
- **Prepare the operation.** Before a university could use the system, it would have to decide who maintains the boxes, who handles conflicts and missing devices, and how the data protection requirements are met.
