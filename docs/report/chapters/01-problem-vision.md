# Problem, Research Question, and Vision

## Initial Situation

Universities lend shared equipment, such as cameras, measuring devices or laptops, to students and staff. The [project assignment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/assignment.md) points out that conventional booking systems are not always directly linked to the actual use of a resource. We assume that, as a consequence, who collected a device, when it was taken and when it came back is often recorded by hand or not at all. Usage costs then have to be estimated rather than measured, and afterwards it is hard to tell whether a reservation was actually used.

## Problem Statement

The [project assignment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/assignment.md) asks for a booking system that links the identification of a user at a terminal with the booking and with the actual use of a resource. It names NFC and Bluetooth Low Energy (BLE) for the identification and gives security a central role: passwords must be stored safely, rights depend on roles, and the wireless exchange must withstand replayed or manipulated messages. Usage costs are to be calculated automatically and invoiced as PDF, and relevant activities must be logged.

## Stakeholders

- **Students and staff** book equipment, start and end their use, return it and see their invoices. They expect a simple process that works without staff on site.
- **Admins** manage accounts, resources, terminals, bookings and invoices, keep the records consistent and read the audit log. They need traceable records and control over who may book what.
- **The coaches** of the module review the requirements and the intermediate results as stakeholders.

## Research Question

How can a user's identity be linked to a reservation and the actual use of a resource, while ensuring security and traceable record-keeping?

From this question follow three sub-questions:

1. How can copied or repeated messages in the communication between the user and the terminal be prevented?
2. How can the start and end times of usage be reliably tracked?
3. How can an invoice be generated based on the recorded usage?

## Objectives

The assignment defines the following objectives:

- **User management:** registration of new users, secure sign-in, password reset and different roles (for example administrator, staff and customers).
- **Booking:** display of available resources and time windows, reservation of rooms, devices or services, booking confirmation and cancellation, and management of the booking status.
- **NFC/BLE integration:** identification of users at the terminal via NFC or BLE, for example with an NFC card or a smartphone, automated check-in and check-out, and secure transmission and processing of the identification data.
- **Billing:** automatic calculation of usage costs, invoices in PDF format and management of the payment status.
- **Security and traceability:** encrypted communication via TLS, secure password storage (for example with Argon2 or bcrypt), role-based access control, protection against replay attacks and audit logs of security-relevant events.

Based on these objectives, the team derived and expanded upon the [requirements](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/requirements.md).

## Vision

It should be easy for users to book and use resources on their own, without on-site staff. Payment should be based solely on actual usage, and every step should be traceable.

## Scope and Constraints

- The result is a prototype, not a production system.
- Identification can be implemented using NFC and/or BLE. The choice is up to the team.
- In addition to the prototype, the project assignment requires a documented software architecture and database structure, as well as testing of the security mechanisms and NFC/BLE integration.
- The project assignment lists the following as optional enhancements: a QR code as an alternative form of identification, a mobile app for Android/iOS, a statistics dashboard, and multi-factor authentication.

Chapter 3 describes how the team specifically defined the scope within this framework.
