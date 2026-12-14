# Problem, Research Question, and Vision

## Initial Situation

Universities lend shared equipment, such as cameras, measuring devices or laptops, to many students and staff. Online booking tools show availability and take reservations, but there they usually stop. Who actually collected a device, when it was taken and when it came back is recorded by hand or not at all. Usage costs are therefore estimated rather than measured, and afterwards nobody can tell whether a reservation was used.

## Problem Statement

The [project assignment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/assignment.md) asks for a booking system that links the identification of a user at a terminal with the booking and with the actual use of a resource. It names NFC and Bluetooth Low Energy (BLE) for the identification and gives security a central role: passwords must be stored safely, rights depend on roles, and the wireless exchange must withstand replayed or manipulated messages. Usage costs are to be calculated automatically and invoiced as PDF, and relevant activities must be logged.

Linking a reservation to physical access raises a practical problem. A terminal that is permanently online needs network installation, maintenance and protection at every location. A terminal without a network connection is easier to install, but then it has to decide on its own whether a request is valid, and its records of check-ins and check-outs must reach the backend in some other way. We chose the second approach: the smartphone carries signed data between backend and terminal, so that neither side has to trust the phone itself. The [architecture overview](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/overview.md) describes this design.

## Stakeholders

- **Students and staff** book equipment, open its compartment with their smartphone, return it and see their invoices. They expect a simple process that works without staff on site.
- **Admins** manage accounts, resources, terminals, bookings and invoices, resolve conflicts between records and read the audit log. They need traceable records and control over who may book what.
- **The coaches** of the module review the requirements and the intermediate results as stakeholders.

## Research Question

How can a booking system link a reservation to the actual use of a shared resource, so that only the authorised user gets access during the booked time and the start and end of use are recorded reliably, even though the terminal at the resource has no network connection?

From this question follow three sub-questions:

1. How can the terminal check a booking without a network connection, and without trusting the smartphone that brings the data?
2. How are check-in and check-out events stored and synchronised so that none is lost or counted twice, and so that the costs can be calculated from them?
3. Which hardware and software allow a team without hardware experience to build a working terminal within a budget of CHF 200?

## Objectives

The objectives follow the goals of the assignment. The detailed [requirements](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/requirements.md) are grouped in the same way.

- **User management:** invitation-based registration, secure sign-in, password reset and the three roles Student, Staff and Admin with role-based rights.
- **Booking:** available resources and time windows, booking, extension and cancellation, and walk-in use without a prior booking where allowed.
- **BLE access:** check-in and check-out at the terminal with the smartphone, protected against copied or replayed messages, and working without a network connection at the terminal.
- **Billing:** automatic cost calculation from the recorded use, PDF invoices and payment status.
- **Security and traceability:** encrypted communication, safely stored passwords, role-based access control and an audit log of relevant events.
- **Evaluation:** functional and security tests of the prototype, reported in Chapter 6.

## Vision

Book a device on the web, open its compartment with the phone, and pay for the time it was actually used. The booking, the access and the invoice belong to one continuous process, and every step leaves a record that admins can trace. The terminal works on its own, so a new compartment only needs power, not a network connection.

## Scope and Constraints

- The result is a prototype, not a production system.
- It consists of a web app, a mobile app for Android and iOS, a backend with a database and one door terminal, the lending box "Lending Station 01".
- Identification uses BLE only. NFC is outside the scope of the implementation.
- The extensions suggested in the assignment, such as a QR code as an alternative identification, multi-factor authentication and a statistics dashboard, are not part of the prototype.
- There is no public self-registration; accounts are created through invitations by an admin.
- The hardware budget for the terminal is CHF 200.
