# Use Cases

This document describes how students, staff and admins use the BLE Booking System, in the web app and in the mobile app. Each use case lists its actor, the requirements it covers, the precondition, the main flow, the alternative flows and the postcondition. The requirements are in [requirements.md](requirements.md).

## Actors

| Actor | Description |
|---|---|
| User | A student or a staff member. Both use the same functions. The resources and time windows they may book depend on their role. |
| Admin | Manages accounts, resources, terminals, bookings, invoices and the audit log. An admin can also use all user functions. |

## Overview

The diagrams show which actor starts which use case, separately for the web app and the mobile app. Use cases available in both apps appear in both diagrams. Student and staff are both users, and an admin can do everything a user can. The diagrams show this as generalizations to User.

![Use cases of the web app](assets/use-cases-web.svg)

![Use cases of the mobile app](assets/use-cases-mobile.svg)

The use cases without an ID are not separate use cases. They show parts that several use cases share, or optional behaviour.

The diagram sources are in [`assets`](assets): `use-cases-web.puml` and `use-cases-mobile.puml`, rendered with PlantUML.

| ID | Use case | Actor | App |
|---|---|---|---|
| [UC-01](#uc-01-register-through-an-invitation) | Register through an invitation | Invited person | Web |
| [UC-02](#uc-02-sign-in-and-sign-out) | Sign in and sign out | User, admin | Web, mobile |
| [UC-03](#uc-03-reset-the-password) | Reset the password | User, admin | Web (request also in mobile) |
| [UC-04](#uc-04-find-and-book-a-resource) | Find and book a resource | User | Web |
| [UC-05](#uc-05-start-a-walk-in) | Start a walk-in | User | Web |
| [UC-06](#uc-06-manage-own-bookings) | Manage own bookings | User | Web |
| [UC-07](#uc-07-check-in-at-the-terminal) | Check in at the terminal | User | Mobile |
| [UC-08](#uc-08-check-out-at-the-terminal) | Check out at the terminal | User | Mobile |
| [UC-09](#uc-09-view-own-invoices) | View own invoices | User | Web |
| [UC-10](#uc-10-manage-own-devices) | Manage own devices | User | Mobile, web |
| [UC-11](#uc-11-manage-accounts-and-invitations) | Manage accounts and invitations | Admin | Web |
| [UC-12](#uc-12-manage-resources) | Manage resources | Admin | Web |
| [UC-13](#uc-13-manage-terminals) | Manage terminals | Admin | Web |
| [UC-14](#uc-14-manage-bookings) | Manage bookings | Admin | Web |
| [UC-15](#uc-15-manage-payment-status) | Manage payment status | Admin | Web |
| [UC-16](#uc-16-review-receipt-conflicts) | Review receipt conflicts | Admin | Web |
| [UC-17](#uc-17-inspect-the-audit-log) | Inspect the audit log | Admin | Web |

## User use cases

### UC-01 Register through an invitation

**Actor:** invited person · **Requirements:** FR-01.02

**Precondition:** an admin has created an invitation for this email address and role (UC-11).

**Main flow:**

1. The person opens the link from the invitation email.
2. The system checks the link and shows the invited email address and role.
3. The person enters their first name, last name, a username and a password of at least 10 characters.
4. The system creates the account with the invited role.

**Alternative flows:**

- The link is unknown, expired (after 72 hours), already used or revoked: the system rejects it. The person has to ask an admin for a new invitation.
- The username is taken or invalid: the system asks for another one.

**Postcondition:** the account exists and is active. The person can sign in.

### UC-02 Sign in and sign out

**Actor:** user, admin · **Requirements:** FR-01.04, FR-01.06

**Precondition:** the account is active.

**Main flow:**

1. The user enters their username or email and their password.
2. The system checks the credentials and starts a session.
3. The user works in the app. The session is renewed in the background.
4. The user signs out. The system ends the session.

**Alternative flows:**

- Wrong credentials: the system shows the same message for every failure, so it does not reveal whether the account exists.
- 5 failed attempts in a row: the account is locked for 15 minutes.
- The account was deactivated: sign-in fails, and an open session cannot be renewed.
- Mobile app: after a restart, the app restores the session without asking for the password again.

**Postcondition:** the user is signed in, or signed out with the session ended.

### UC-03 Reset the password

**Actor:** user, admin · **Requirements:** FR-01.05

**Precondition:** the user has an account and access to its email address.

**Main flow:**

1. The user requests a password reset with their email address, in the web app or on the login screen of the mobile app.
2. The system sends a reset link by email.
3. The user opens the link and sets a new password.

**Alternative flows:**

- The link is expired (after 1 hour), already used or invalid: the system rejects it. The user can request a new one.

**Postcondition:** the new password is set. The old one no longer works.

### UC-04 Find and book a resource

**Actor:** user · **Requirements:** FR-02.01, FR-03.03, FR-04.01, FR-04.02

**Precondition:** the user is signed in.

**Main flow:**

1. The user opens the resource catalog and selects a resource.
2. The system shows the free time slots, in steps of 30 minutes, for the time windows the user's role may book.
3. The user selects a start and a duration of at most 4 hours.
4. The system checks again that the slot is free and allowed, and saves the booking.
5. The system sends a confirmation email.

**Alternative flows:**

- The slot was booked by someone else in the meantime: the system rejects the booking. The user chooses another slot.
- The start is in the past, more than 30 days ahead or outside an allowed time window: the system rejects the booking.
- The email cannot be sent: the booking stays valid. The failure is recorded in the audit log.

**Postcondition:** the booking exists with status `BOOKED`.

### UC-05 Start a walk-in

**Actor:** user · **Requirements:** FR-03.05

**Precondition:** the user is signed in. The resource is free now and the user's role may book it at this time.

**Main flow:**

1. The user opens a resource. The system shows how long it is free from now.
2. The user selects a duration.
3. The system creates a booking that starts now.
4. The user continues with the check-in (UC-07).

**Alternative flows:**

- The resource is not free now or not allowed for the user's role: the system offers no walk-in.

**Postcondition:** the booking exists with status `BOOKED` and can be checked in immediately.

### UC-06 Manage own bookings

**Actor:** user · **Requirements:** FR-04.03, FR-04.04, FR-04.05

**Precondition:** the user is signed in.

**Main flow:**

1. The user opens their bookings. The system shows the current and past bookings with their status.
2. The user extends a booking. The system checks that the extra time is free and saves it.
3. Or the user cancels a booking. The system sets it to `CANCELLED` and sends an email.

**Alternative flows:**

- Less than 10 minutes before the start, or after check-in: the booking can no longer be extended or cancelled. FR-04.03 also asks for extension during use; this is a [known limitation](requirements.md#known-limitations).
- The extension is not free: the system rejects it.
- A booking that is `COMPLETED`, `CANCELLED` or `NO_SHOW` cannot be changed.

**Postcondition:** the booking is extended or cancelled, or unchanged.

### UC-07 Check in at the terminal

**Actor:** user · **Requirements:** FR-02.02, FR-05.01, FR-05.02, FR-05.03, NFR-01.03

**Precondition:** the user is signed in on the mobile app, and the phone is registered (UC-10). The booking is `BOOKED`, and the check-in window is open: from 10 minutes before the start until 10 minutes before the end. Bluetooth is on.

**Main flow:**

1. The user selects the booking in the app.
2. The app requests a ticket from the backend.
3. The user selects the terminal from the list of nearby terminals.
4. The app connects and checks the terminal's identity.
5. The terminal checks the ticket and lets the phone prove its identity with the device key.
6. The terminal records the check-in, releases the latch and returns a signed receipt.
7. The app uploads the receipt. The backend sets the booking to `CHECKED_IN`.

**Alternative flows:**

- Outside the check-in window, or no active terminal for the resource: the backend issues no ticket.
- The user selected the wrong terminal: the identity check fails before any data is sent.
- Bluetooth is off or a permission is missing: the app explains what to do.
- The connection drops during the check-in: the app keeps the operation and asks the terminal for the result on the next connection. The check-in is never performed twice.
- The upload fails: the door is already open. The app keeps the receipt and uploads it later.
- No check-in before the end of the booking: the booking becomes `NO_SHOW` and a reduced price is charged.

**Postcondition:** the compartment is open and the booking is `CHECKED_IN`.

Details: [architecture overview](../architecture/overview.md#from-booking-to-invoice), [BLE protocol](../specs/ble/protocol.md), [advertising and discovery](../specs/ble/advertising-and-discovery.md)

### UC-08 Check out at the terminal

**Actor:** user · **Requirements:** FR-05.02, FR-06.01, FR-06.03

**Precondition:** the booking is `CHECKED_IN` with this phone. The user has returned the item and closed the door.

**Main flow:**

1. The user selects the booking and the terminal in the app.
2. The app connects and checks the terminal's identity.
3. The phone proves its identity with the device key.
4. The terminal records the check-out, locks the latch and returns a signed receipt.
5. The app uploads the receipt. The backend sets the booking to `COMPLETED` and creates the invoice.

**Alternative flows:**

- The door is open: the terminal refuses the check-out.
- Another phone tries to check out: the terminal refuses it.
- The connection drops or the upload fails: as in UC-07.
- No check-out within 24 hours after the end: the booking becomes `COMPLETED` automatically, and the booked price plus a fixed fee are charged.

**Postcondition:** the compartment is locked, the booking is `COMPLETED` and an invoice exists.

### UC-09 View own invoices

**Actor:** user · **Requirements:** FR-06.03, FR-06.04

**Precondition:** the user is signed in.

**Main flow:**

1. The user opens their invoices. The system shows the amount and the payment status of each one.
2. The user opens an invoice and downloads the PDF with the Swiss QR bill.

**Postcondition:** none. The data is only read.

Details: [billing](../specs/api/billing.md)

### UC-10 Manage own devices

**Actor:** user · **Requirements:** FR-05.01, NFR-01.02

**Precondition:** the user is signed in.

**Main flow:**

1. After sign-in, the mobile app registers the phone's public key with the backend. The key is created on the phone and never leaves it.
2. In the web app, the user sees their registered devices.
3. The user revokes a device, for example a lost phone.

**Alternative flows:**

- A user can have at most 3 active devices. A fourth registration revokes the oldest one.

**Postcondition:** only the devices still registered can check in or check out.

Details: [mobile app](../architecture/mobile.md)

## Admin use cases

### UC-11 Manage accounts and invitations

**Actor:** admin · **Requirements:** FR-01.01, FR-01.02, FR-01.03

**Precondition:** the admin is signed in.

**Main flow:**

1. The admin invites a person by email address and role: student, staff or admin. The system sends the invitation (UC-01).
2. The admin searches the accounts by role, status or name.
3. The admin changes the name or the role of an account, or deactivates it.

**Alternative flows:**

- The admin revokes an invitation that was not yet used.
- The admin invites many people at once with a CSV file (email and role, up to 200 rows). The system shows the rows for a check and invites the ones that are valid; the result tells for each row what happened.
- An admin cannot deactivate or demote themselves.
- A deactivated account loses all sessions and can no longer sign in.

**Postcondition:** the account or invitation is changed. The change is recorded in the audit log.

### UC-12 Manage resources

**Actor:** admin · **Requirements:** FR-03.01, FR-03.02, FR-01.07

**Precondition:** the admin is signed in.

**Main flow:**

1. The admin creates or edits a resource: name, description, type, position, price per hour and weekly time windows. Each time window says which role may book it.
2. The admin deactivates a resource that should no longer be booked.

**Alternative flows:**

- Deactivating a resource cancels its future bookings that can still be cancelled, and the owners receive an email. Checked-in bookings continue.

**Postcondition:** the resource is saved, or no longer bookable. Its booking and invoice history stays.

### UC-13 Manage terminals

**Actor:** admin · **Requirements:** FR-05.06

**Precondition:** the admin is signed in. The resource exists.

**Main flow:**

1. The admin registers a terminal for a resource. The system returns a provisioning bundle.
2. The admin installs the bundle on the terminal over USB. The terminal starts advertising.
3. The admin changes the terminal status when needed.

**Alternative flows:**

- `INACTIVE`, for example during maintenance: no new tickets, but receipts are still accepted.
- `REMOVED`, for a lost or compromised terminal: no tickets, and its receipts are rejected. This is final. A replacement is registered as a new terminal.

**Postcondition:** the terminal is registered, or its status is changed.

### UC-14 Manage bookings

**Actor:** admin · **Requirements:** FR-04.03, FR-04.05

**Precondition:** the admin is signed in.

**Main flow:**

1. The admin searches all bookings by period, status or resource.
2. The admin cancels a booking, with the same rules as the owner (UC-06).
3. The owner receives an email.

**Postcondition:** the booking is cancelled. The cancellation is recorded in the audit log.

### UC-15 Manage payment status

**Actor:** admin · **Requirements:** FR-06.04, FR-06.05

**Precondition:** the admin is signed in.

**Main flow:**

1. The admin lists all invoices and filters them by status.
2. The admin changes the status of an invoice to `DUE`, `PENDING` or `PAID`.
3. The system records who changed it and when, and emails the user.

**Postcondition:** the invoice has the new status. Its amount and PDF stay unchanged.

### UC-16 Review receipt conflicts

**Actor:** admin · **Requirements:** FR-05.04

**Precondition:** the admin is signed in. A receipt from a terminal did not match its booking, for example because the booking was cancelled or the receipt came from another phone.

**Main flow:**

1. The admin opens the list of receipt conflicts and their reasons.
2. The admin checks the case and marks it as resolved, with a note.

**Postcondition:** the conflict is resolved. The receipt stays stored.

Details: [recovery and synchronization](../specs/ble/recovery-and-sync.md)

### UC-17 Inspect the audit log

**Actor:** admin · **Requirements:** FR-07.03, FR-07.04

**Precondition:** the admin is signed in.

**Main flow:**

1. The admin opens the audit log.
2. The admin filters the entries by period, action, actor or outcome.

**Alternative flows:**

- Users who are not admins have no access to the audit log.

**Postcondition:** none. Entries cannot be changed or deleted in the app.
