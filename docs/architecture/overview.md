# Architecture Overview

The BLE Booking System lets HSLU students and staff book shared equipment and collect it from a locked compartment with their smartphone. This document describes the main components, how they communicate and how a booking runs from reservation to invoice.

The central design decision is that **the door terminal has no network connection**. It checks access locally, using data signed by the backend. The smartphone carries signed messages between the two, so neither side has to trust the phone.

## Components

```mermaid
flowchart LR
    web["Web app<br/>React"]
    app["Mobile app<br/>Kotlin Multiplatform core,<br/>native Android and iOS"]
    backend["Backend<br/>Spring Boot"]
    db[("PostgreSQL")]
    mail["Mail provider<br/>SMTP or Brevo"]
    terminal["Door terminal<br/>Arduino Nano ESP32"]

    web -->|"HTTPS, REST"| backend
    app -->|"HTTPS, REST"| backend
    app <-->|"BLE, TLS"| terminal
    backend --> db
    backend --> mail
```

The components are listed by their importance for the booking and access flow.

### 1. Backend

Central authority: decides who may book and who gets access.

- Manages users, resources, bookings and registered devices.
- Enforces the booking rules and prevents overlapping bookings.
- Issues the signed tickets that allow a check-in.
- Verifies terminal receipts and updates the booking status.
- Creates invoices, sends emails and keeps the audit log.

The backend is one application divided into modules with declared dependencies. [`ModularityIT`](../../backend/src/test/java/ch/hslu/blebooking/backend/ModularityIT.java) checks these boundaries.

Code: [`backend`](../../backend) · Details: [backend.md](backend.md)

### 2. Door terminal

Guards the compartment: decides on the spot whether to open it, without a network connection.

- Verifies the ticket and the identity of the phone.
- Controls the latch and reads the door contact.
- Records each check-in and check-out as a signed receipt.

Each terminal serves exactly one resource.

Code: [`terminal/firmware`](../../terminal/firmware) · Details: [terminal.md](terminal.md)

### 3. Mobile app

The user's key, and the only link between terminal and backend.

- Shows the user's active bookings.
- Performs check-in and check-out at the terminal.
- Proves the identity of the phone with a key that never leaves it.
- Carries receipts to the backend and signed updates to the terminal.

The app makes no access decisions.

Code: [`mobile`](../../mobile) · Details: [mobile.md](mobile.md)

### 4. Web app

User interface for booking and administration.

- **Users** search resources, create and manage bookings, start a walk-in, view invoices and manage their devices.
- **Admins** manage resources, terminals, users, bookings and invoices, resolve receipt conflicts and read the audit log.

The web app does not communicate with the terminal. The backend enforces all rules and permissions.

Code: [`web`](../../web) · Details: [web.md](web.md)

### 5. Database

Permanent storage for the backend, which is the only component that accesses it.

- Stores all central data, including receipts, invoices and the audit log.
- Rejects overlapping bookings with a constraint, even if two requests arrive at the same time.

Code: [`db/migration`](../../backend/src/main/resources/db/migration) · Details: [data-model.md](data-model.md)

## Communication paths

| Path | Transport | Authentication |
|---|---|---|
| Web app or mobile app → backend | REST with JSON over HTTPS (plain HTTP in local development) | Access token (JWT, 15 minutes), renewed with a refresh token (7 days) |
| Mobile app ↔ terminal | TLS over a BLE L2CAP channel, carrying JSON messages | The app checks the terminal's public key. The terminal checks a signed ticket (check-in only) and a signature from the device key. |
| Terminal → backend | No direct connection. The app uploads signed receipts. | Terminal signature |
| Backend → terminal | No direct connection. The app delivers signed updates, which contain the current time and the last receipt stored without gaps. | Backend signature |
| Backend → mail provider | SMTP or the Brevo HTTP API | Provider credentials |

BLE advertising only helps the app find nearby terminals. It does not prove a terminal's identity; that happens in the TLS handshake.

Inside the backend, modules call each other's public interfaces. Follow-up work runs through events after the transaction commits: for example, `BookingFinished` triggers the invoice and `BookingConfirmed` triggers the confirmation email.

## Key technology choices

| Area | Choice | Reason |
|---|---|---|
| Backend | Java 25, Spring Boot 4.1 | The team knows Java, and Spring covers security, persistence and validation. |
| Backend structure | Spring Modulith | Clear module boundaries without the effort of running several services. |
| Database | PostgreSQL 18 | An exclusion constraint prevents overlapping bookings, even with concurrent requests. |
| Web | React 19, TypeScript, Vite | Single-page app, served as static files by nginx. |
| Mobile | Kotlin Multiplatform with native UIs (Jetpack Compose, SwiftUI) | Session, ticket and protocol logic is written once. BLE, key storage and UI stay native. |
| Terminal | Arduino Nano ESP32, C++ with the Arduino framework | BLE on a compact board, with ready libraries for the servo and clock. See [hardware selection](../hardware/selection.md) and [firmware stack](../hardware/firmware-stack.md). |
| Signatures | ECDSA P-256 for tickets, receipts and device proofs | Available in Android Keystore, Java and the ESP32 libraries. The terminal only needs public keys to check tickets. |

## From booking to invoice

```mermaid
sequenceDiagram
    actor User
    participant Web as Web app
    participant App as Mobile app
    participant Backend
    participant Terminal

    User->>Web: Book a resource
    Web->>Backend: Create booking
    Backend-->>User: Confirmation email

    Note over User,Terminal: Check-in
    User->>App: Select booking and terminal
    App->>Backend: Request ticket
    Backend-->>App: Signed ticket and terminal public key
    App->>Terminal: Connect, check terminal key, send ticket
    Terminal-->>App: Challenge
    App->>Terminal: Challenge signed with the device key
    Terminal->>Terminal: Save event, release latch
    Terminal-->>App: Signed receipt
    App->>Backend: Upload receipt
    Backend->>Backend: BOOKED → CHECKED_IN

    Note over User,Terminal: Check-out, same exchange without a ticket
    User->>App: Return item, close door, start check-out
    App->>Terminal: Connect, check terminal key, request check-out
    Terminal-->>App: Challenge
    App->>Terminal: Challenge signed with the device key
    Terminal->>Terminal: Save event, lock latch
    Terminal-->>App: Signed receipt
    App->>Backend: Upload receipt
    Backend->>Backend: CHECKED_IN → COMPLETED, create invoice
    Backend-->>User: Invoice email
```

1. **Book.** The user reserves a time slot in the web app. A walk-in booking starts immediately and follows the same path from here on. A booking can be extended or cancelled until 10 minutes before it starts.
2. **Get a ticket.** At check-in, the app requests a ticket from the backend. This is possible from 10 minutes before the start until 10 minutes before the end. The ticket is valid for at most 30 minutes and only for this booking, terminal and device key.
3. **Check in.** The terminal checks the ticket offline and asks the phone to sign a random challenge, so a copied ticket is useless on another phone. It saves the event before it releases the latch and returns a receipt.
4. **Synchronize.** The app uploads the receipt and the backend updates the booking. If the upload fails, the app keeps the receipt and retries later. Uploading the same receipt twice has no further effect.
5. **Check out.** This needs no ticket, but it must be done with the phone that checked in and with the door closed. The terminal saves the event, locks the latch and returns a receipt, which the app uploads as before.
6. **Invoice.** When the booking ends, the backend calculates the price and creates a PDF invoice with a Swiss QR bill. See [billing](../specs/api/billing.md).

### When something goes wrong

| Situation | Behaviour |
|---|---|
| No check-in before the booking ends | The booking becomes `NO_SHOW` and the user is charged a reduced price. |
| No check-out within 24 hours after the end | The booking becomes `COMPLETED`. The booked price and a fixed fee are charged. |
| The connection drops during check-in or check-out | The app keeps the operation ID and asks the terminal for the result on the next connection. The action is never performed twice. |
| A receipt does not match the booking, for example because it was cancelled | The receipt is stored and shown to an admin as a conflict. |

## Related documents

- [REST API](../specs/api/rest-api.md)
- [BLE protocol](../specs/ble/protocol.md) and [terminal discovery](../specs/ble/advertising-and-discovery.md)
- [Offline operation and synchronization](../specs/ble/recovery-and-sync.md)
- [Security concept](security.md)
- [Deployment](deployment.md) and [local setup](../local-setup.md)
