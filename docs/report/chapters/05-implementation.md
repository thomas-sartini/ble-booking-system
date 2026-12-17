# Implementation

This chapter describes the system we built from the concept in [Chapter 3](03-ideas-and-concepts.md#ideas-and-concepts): its architecture, the implementation of each component, how the components work together, and the main challenges and decisions. The technical documentation in the repository describes every part in detail. This chapter summarizes it and links to it.

## System Overview

### Architecture

The system consists of the backend with its database, the web app, the mobile app for Android and iOS, and the door terminal. Backend and web app run on the hosting platform Railway. The terminal has no network connection.

![Implemented system architecture. The phone is the only link between the offline terminal and the backend.](../assets/implementation/system-architecture.png){#fig-system-architecture width=100%}

| Component | Technology | Documentation |
|-----------|------------------------------------------|------------|
| Backend | Java, Spring Boot, Spring Modulith, PostgreSQL | [Backend](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/backend.md), [data model](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/data-model.md) |
| Web app | React, TypeScript | [Web](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/web.md) |
| Mobile app | Kotlin Multiplatform core, native Android and iOS apps | [Mobile](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/mobile.md) |
| Door terminal | Arduino Nano ESP32, C++ with the Arduino framework | [Terminal](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/terminal.md), [hardware](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/assembly.md) |

: Implemented components

Two contracts connect the components: the [REST API](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/api/rest-api.md) between the apps and the backend, and the [BLE protocol](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/ble/protocol.md) between the app and the terminal. The [security architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/security.md) describes the keys and the threat model across all components.

### End-to-End Flow

The terminal has no network connection, so the backend and the terminal communicate through signed messages that the phone carries:

- **Ticket.** The permission to open the box, issued by the backend for one booking, one terminal and one phone, and valid for a short time.
- **Receipt.** The terminal's signed record of a check-in or check-out, which the backend verifies before it updates the booking.
- **Terminal update.** The backend's signed confirmation of the receipts it has received, which also carries the current time.

The phone cannot change any of these messages without breaking the signature. The figure below shows a check-in. In the same connection, the app also collects the receipts of earlier users that are still waiting at the terminal, so the next phone with internet access can upload pending receipts. A check-out uses the same phone, requires a closed door and creates a receipt without a new ticket. It ends the booking, which creates the invoice. What happens when something fails on the way is described in [recovery and synchronization](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/ble/recovery-and-sync.md).

![Check-in across the components. The terminal and the backend never communicate directly.](../assets/implementation/check-in-flow.png){#fig-check-in-flow width=75%}

## Backend

The backend is the central authority: it decides who may book, issues the signed tickets for the terminal, evaluates the terminal receipts and creates the invoices.

### Structure

The backend is a modular monolith (one application, divided into modules with clear boundaries) with nine modules:

| Module | Responsibility |
|------------|------------------------------------------------------------|
| `user` | Users, roles and account status |
| `auth` | Login, sessions, invitations and password reset |
| `resource` | Resources, opening windows, prices and their terminals |
| `device` | Registered phones and their public keys |
| `booking` | Bookings, availability and status changes |
| `ticket` | Signed tickets and terminal updates, receipt upload |
| `invoice` | Price calculation and PDF invoices |
| `notification` | Emails |
| `audit` | Log of security-relevant events |

: Backend modules

Tests ensure that modules use only each other's public interface. Follow-up work, such as invoices and emails, runs through stored events, so it survives a restart.

### Bookings and Consistency

Besides normal bookings, users can start a walk-in (a booking that begins immediately). A background job marks bookings without check-in as a no-show (the user never came to the box) and closes bookings without check-out one day after their end.

Users, the app and this job can change the same booking at the same moment. The database therefore enforces three rules:

- **No overlaps.** A booking that overlaps another booking of the same resource is rejected.
- **One change at a time.** A booking is locked while it is being changed.
- **No duplicates.** A receipt uploaded twice or a second invoice for the same booking is rejected.

### Receipts and Invoices

A receipt that does not fit its booking, such as a check-in after a no-show, is not rejected but marked for an admin, because the event really happened at the box.

At the end of a booking, the backend calculates the price from the recorded use and creates a PDF invoice with a Swiss QR bill ([billing](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/api/billing.md)).

### Accounts and Security

Accounts are created only through an invitation from an admin. Users can only see their own data, and admin functions require the admin role. Security-relevant events are written to an audit log (a record of who did what and when). Sessions and their renewal are described in the [security architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/security.md).

## Web App

The web app is the interface for booking and administration. It never communicates with a terminal.

- **Users** browse the resources with an availability calendar, book, extend and cancel bookings, download their invoices and manage their registered phones.
- **Admins** manage resources, terminals, users and invoices, resolve receipt conflicts and read the audit log.

The backend enforces every rule. The web app only hides actions that cannot succeed and shows the backend's error messages. All requests go through one API client that renews the session automatically.

## Mobile App

The mobile app is the user's key at the terminal and the only link between the terminal and the backend. After signing in, the user sees the bookings that are ready for check-in or check-out, selects the terminal nearby and starts the action. On the first sign-in, the app registers the phone with the backend. A user can register at most three phones.

All logic that must behave the same on both platforms (Android and iOS) is written once in a shared Kotlin Multiplatform core:

- **Session.** Sign-in and automatic renewal of the session. The core talks to the backend with the library Ktor, which works on both platforms.
- **Device registration.** Creating the device key (a private key that identifies the phone) and registering it with the backend.
- **Terminal protocol.** Connecting to the terminal, checking that it is the right one, and running check-in and check-out.
- **Recovery.** Each operation is saved before it starts, so an interrupted check-in or check-out can be resolved at the next connection.
- **Receipts.** Receipts are kept until they are uploaded, including those of other users collected at the terminal.

The native apps contain the user interface, built with Jetpack Compose on Android and SwiftUI on iOS, and the platform-specific parts:

| Adapter | Android | iOS |
|--------------|-------------------------------------------|-------------------------------------------|
| BLE connection | Android Bluetooth API, TLS with Bouncy Castle | Core Bluetooth, TLS with OpenSSL |
| Device key | Android Keystore | Secure Enclave |
| Secure storage | Encrypted files | Keychain |

: Native adapters of the mobile app

The device key never leaves the phone. The terminal asks for a signature with it, so a copied ticket is useless on another phone.

## Door Terminal

The terminal guards the compartment of a wooden lending box. It checks requests from the app, records every event as a signed receipt and moves the latch, without any network connection.

### Hardware

An Arduino Nano ESP32 moves the latch with a servo (a small motor that turns to a set angle) and reads a door contact. A clock with a backup battery, a buzzer and an LED complete the terminal, and the prototype stayed within the budget of CHF 200. Wiring and power supply are described in the [assembly](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/assembly.md), the parts in the [selection](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/selection.md) and the [purchases](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/purchases.md).

### Firmware

The firmware is written in C++ with the Arduino framework ([firmware stack](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/firmware-stack.md)). The protocol logic is separated from the hardware, so it can be tested on a PC.

The terminal stores each event and its receipt completely before it moves the latch. In this way, a power loss can never leave an open latch without a record.

### Offline Operation

- **Unreliable clock.** If the clock has lost its time, the terminal refuses check-ins until a phone brings the current time from the backend.
- **Forgotten check-out.** If the user does not check out, the terminal ends the loan shortly after the booking end and locks the latch once the door is closed.

## Deployment

The system runs in two environments ([deployment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/deployment.md)):

- **Hosted.** Backend, web app and database run on Railway and are updated automatically after every merge to `main` that passed the checks.
- **Local.** Docker Compose starts the same setup on a developer's computer, with a mail catcher instead of real emails ([local setup](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/local-setup.md)).

The app is installed from the development tools, and the terminal is flashed and registered over USB.

## Challenges and Decisions

The concept and the reasons for the main technology choices are described in [Chapter 3](03-ideas-and-concepts.md#ideas-and-concepts). During the implementation, the following technical problems came up:

| Area | Challenge | Decision |
|-----------|-----------------------------------|-----------------------------------|
| Terminal | The board's standard BLE library does not support the L2CAP channels the protocol needs. | We switched to the NimBLE library. |
| Terminal | The board's TLS library supports only TLS 1.2 and cannot link a proof to the connection. | All sides use TLS 1.2, and a fresh challenge per connection makes recorded proofs useless. |
| Mobile | Android and iOS provide the L2CAP channel without TLS. | The apps add TLS themselves with an existing library on each platform. |
| Terminal | Power can fail between storing an event and moving the latch. | Every record is stored completely before the latch moves. |
| Mobile, terminal | The connection can drop after the terminal acted but before the app got the answer. | The app saves an operation ID first and later asks the terminal for the result. |
| Terminal | Receipts wait on the terminal until a phone collects them, and its storage is small. | When the storage is almost full, the terminal refuses new check-ins but still hands out receipts. |
| Backend | Users, the app and the background job can change the same booking at once. | Database constraints and locks prevent conflicts, tested with parallel requests. |
| Hardware | The servo draws a current peak when it starts. | It is powered directly from the adapter, with a capacitor as a buffer. |
| Deployment | Railway blocks outgoing SMTP. | Emails are sent through the HTTP API of Brevo. |

: Technical challenges during the implementation

Limits accepted for the prototype, such as relay attacks, are discussed in [Chapter 7](07-outlook.md#outlook).
