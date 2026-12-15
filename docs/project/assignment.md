# Project Assignment

The project is based on the assignment *NFC/BLE-Buchungssystem mit sicherer Benutzerverwaltung* (NFC/BLE booking system with secure user management), issued by HSLU Informatik for the IIP module. The original is in German: [assignment.pdf](assignment.pdf) (version 0.1, 26 August 2026).

This document summarizes the assignment in English and shows how the BLE Booking System implements it.

## Introduction

The assignment asks for a digital booking and management system that makes the use of rooms, devices or other resources simple and secure. Users identify themselves at a terminal with an NFC card or a smartphone, over NFC or BLE, and can then book an available resource or start using it. The system combines secure user management with booking, check-in, check-out and billing.

The project covers software architecture, databases, networks, IT security and mobile computing. The result is a working prototype, tested with concrete scenarios.

## Problem

Shared resources such as meeting rooms, devices or services need central management of users, availability and bookings. Booking systems are often not linked to the actual use of a resource. The main challenge is to link the identity of a user to the booking and to the actual use of the resource, while protecting personal data and security-relevant operations.

The system must solve these problems:

- secure registration and authentication of users
- management of different user roles
- simple identification over NFC or BLE
- management and reservation of resources
- linking bookings to check-in and check-out
- traceable logging of activities
- secure processing and storage of sensitive data
- automatic calculation and management of costs and invoices

Security is especially important: encrypted communication, securely stored passwords and role-based access rights. The NFC and BLE communication must be protected against replay and other manipulation attacks.

## Goals

The goal is the design and prototype of a secure booking system based on NFC or BLE.

| Area | The assignment asks for | The system implements |
|---|---|---|
| User management | Registration of new users, secure login and authentication, roles (for example administrator, staff and customer), password reset and account management, role-based access rights | Registration through an invitation from an admin, login with access and refresh tokens, the roles student, staff and admin, password reset by email. Admins manage user accounts: name, role and status. |
| Booking | Available resources and time slots, reservation of rooms, devices or services, booking confirmation and cancellation, booking status | Availability per resource and role, booking, extension, walk-in, cancellation, confirmation emails and a booking status from `BOOKED` to `COMPLETED` |
| NFC and BLE | Identification of a user by NFC card or smartphone, detection of users over BLE, automated check-in and check-out, secure transfer and processing of identification data | Identification by smartphone over BLE. The app finds the terminal, and the user starts check-in or check-out in the app. The terminal checks a signed ticket and the phone's device key offline. |
| Billing | Automatic calculation of usage costs, invoices as PDF, payment status | Price calculated when the booking ends, PDF invoice with a Swiss QR bill, payment status `DUE`, `PENDING` or `PAID` |
| Security and traceability | TLS, password hashing for example with Argon2 or bcrypt, role-based access control, replay protection, audit log for security-relevant events | HTTPS and TLS over BLE, Argon2, role checks in the backend, signed challenges and short-lived tickets, audit log for security-relevant events |

Details: [architecture overview](../architecture/overview.md), [security concept](../architecture/security.md), [BLE security](../specs/ble/security.md), [billing](../specs/api/billing.md).

## Expected results

The result is a working prototype. It must demonstrate at least:

- user registration and login
- management of user roles
- creating and managing resources
- available time slots
- creating, changing and cancelling bookings
- identification over NFC and/or BLE
- check-in and check-out
- automatic calculation of usage costs
- an invoice as PDF
- management of the payment status
- logging of relevant activities
- secure authentication and authorization

In addition:

| Deliverable | Where |
|---|---|
| Software architecture | [Architecture overview](../architecture/overview.md) and the documents linked from it |
| Database structure | [Data model](../architecture/data-model.md) |
| Tests of the security mechanisms and of the NFC/BLE integration | [Expected results](expected-results.md) and the component tests |

## Approach

The assignment describes the following approach:

1. **Requirements analysis.** Define the user roles, use cases and functions. Scenarios: register and log in, search and book a resource, identify a user over NFC/BLE, use a resource and check in, end the use and check out, calculate costs and create an invoice, administer users and resources. See [use cases](use-cases.md) and [requirements](requirements.md).
2. **System architecture.** A frontend, a backend and a relational database. The technology is chosen in the project and must be justified.
3. **Data model.** At least users, roles, resources, bookings, invoices, payments, and activity and audit logs, with relations between them. See [data model](../architecture/data-model.md).
4. **Implementation.** In steps: first user management and booking, then NFC/BLE, check-in and check-out, and billing. Each step is tested and improved.
5. **Security concept.** Considered from the start: TLS, Argon2 or bcrypt, JWT/OAuth2 for authentication and authorization, role-based access control, secure processing of NFC/BLE identification data, replay protection and audit logs. See [security concept](../architecture/security.md).
6. **Testing and evaluation.** Defined test cases check the functions and the security mechanisms, for example that only authorized users can book, roles are enforced, NFC/BLE identification is processed correctly, check-in and check-out work reliably, bookings are stored correctly, invoices are correct and security-relevant activities are logged. See [expected results](expected-results.md).

### Technologies

| Area | Suggested | Chosen |
|---|---|---|
| Frontend | React, Angular or Flutter | React web app, plus a mobile app for Android and iOS |
| Backend | Java Spring Boot, Node.js or ASP.NET | Java Spring Boot |
| Database | PostgreSQL or MySQL | PostgreSQL |
| NFC and BLE | Android API or Flutter NFC/BLE plugins | Native BLE APIs on Android and iOS, with a shared Kotlin Multiplatform core |
| Authentication | JWT and OAuth2 | JWT access tokens with refresh tokens |

The reasons for each choice are in the [architecture overview](../architecture/overview.md#key-technology-choices).

### Tools and documentation

The assignment suggests common tools: an IDE, Git, a relational database, an NFC-capable smartphone or NFC card, a BLE-capable device, API test tools such as Postman, UML tools, test frameworks for frontend and backend, and tools for PDF invoices.

The documentation can cover the system architecture, data model, use cases, security concept and test results. See the [documentation overview](../README.md).

## Optional extensions

The assignment lists possible extensions. The final scope is set during the project and prioritized by the available time.

| Extension | Included |
|---|---|
| Native or cross-platform mobile app for Android and iOS | Yes. It is the only way to check in and check out. |
| Notifications for bookings and cancellations | Yes, by email |
| QR code as an alternative to NFC or BLE | No |
| Dashboard with usage and booking statistics | No |
| Multi-factor authentication (MFA) | No |
| Further analysis of resource usage | No |

## Project decisions

These decisions were made by the team and are not part of the assignment:

- **BLE only.** The assignment allows NFC or BLE. The project implements only BLE, with the smartphone as the user's key. NFC is out of scope.
- **Hardware budget.** The physical prototype of the terminal has a budget of CHF 200.
