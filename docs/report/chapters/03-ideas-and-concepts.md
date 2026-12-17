# Ideas and Concepts

This chapter explains **why** the BLE Booking System looks the way it does. It separates the requirements of the assignment from the decisions of the team, compares the alternatives for the main technical and architectural questions and states the reasons for each choice. It also answers the questions raised at the end of Chapter 2 and names the risks the team expected. How the chosen concept was implemented and validated is described in Chapters 5 and 6.

## Starting Point: The Assignment

The [project assignment](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/project/assignment.md) describes *what* the system must do, not *how*. It requires a booking system with secure user management in which users identify themselves at a terminal over NFC or BLE. The mandatory scope covers five areas:

| Area | Required by the assignment |
|---|---|
| User management | Registration, secure login, roles, password reset, role-based access rights |
| Booking | Available resources and time slots, reservation, confirmation, cancellation, booking status |
| NFC/BLE integration | Identification by NFC card or smartphone, automated check-in and check-out, secure transfer of identification data |
| Billing | Automatic calculation of usage costs, PDF invoices, payment status |
| Security and traceability | TLS, password hashing (Argon2 or bcrypt), role-based access control, replay protection, audit log |

: Mandatory scope of the assignment

The assignment suggests technologies (React, Angular or Flutter; Spring Boot, Node.js or ASP.NET; PostgreSQL or MySQL; JWT and OAuth2) but leaves the choice to the team, which must justify it. It also lists optional extensions: a mobile app, notifications, a QR code as alternative identification, a statistics dashboard, multi-factor authentication and further analysis of resource usage.

## Project Decisions on Scope

Within this framework, the team made the following decisions. They are not part of the assignment.

| Decision | Reason |
|---|---|
| **Identification only over BLE with the smartphone**, no NFC | See the evaluation below. One technology done well was preferred to two done partially. |
| **Mobile app** (optional) included | The smartphone is the user's key; without an app, BLE identification is not possible. |
| **Email notifications** (optional) included | Users must learn about confirmations, changes, cancellations and invoices without opening the app. |
| **Registration by invitation** from an admin | Only members of the university may borrow equipment. Open self-registration would need an additional check of the university affiliation. |
| **QR code** (optional) excluded | A QR code is static and can be photographed or shared, so it would weaken the replay protection that the assignment requires. BLE already covers the identification. |
| **Statistics dashboard and usage analysis** (optional) excluded | They do not contribute to the research question. The admin lists of bookings, invoices and the audit log cover the needs of the prototype. |
| **Multi-factor authentication** (optional) excluded | Access at the door already requires the device key that is bound to the phone's secure hardware, in addition to the password. Accounts are protected by Argon2, a login lockout and short-lived tokens. MFA for the web login remains a possible extension. |
| **Hardware budget of CHF 200** for the terminal prototype | Keeps the prototype affordable and forces simple, available parts. |

: Decisions of the team on scope

## Evaluation Method

The main technical and architectural decisions are compared with **weighted decision matrices**. For each decision, the criteria were derived from the requirements and from the findings of Chapter 2, and weighted according to their importance for the project. Each alternative is rated from 0 to 10 per criterion (10 = best); the weighted value is shown in brackets.

The matrix for the firmware framework was created during the spike T-047, when the decision was made. **All other matrices were reconstructed retrospectively** at the end of the project from the reasons documented at the time in the spikes, the old design documents and the decision log of the BLE protocol. They make the reasoning transparent and comparable; the decisions themselves were taken earlier, in team discussions, without numerical scores.

## Identification at the Terminal: NFC or BLE

The assignment allows NFC, BLE or both. Chapter 2 showed that both are used to turn a phone into a key, and that card-based NFC credentials can be cloned when weak cryptography is used [@garcia2008mifare; @unsaflok2024].

| Criterion | Weight | NFC card | NFC with smartphone | BLE with smartphone | PIN or QR code |
|---|---|---|---|---|---|
| Protection against copying and replay | 30 % | 4 (1.2) | 8 (2.4) | 10 (3.0) | 2 (0.6) |
| Can be built by the team on Android and iOS | 20 % | 6 (1.2) | 4 (0.8) | 10 (2.0) | 10 (2.0) |
| No extra hardware at the terminal | 15 % | 4 (0.6) | 4 (0.6) | 10 (1.5) | 4 (0.6) |
| No extra credential for the user | 15 % | 2 (0.3) | 10 (1.5) | 10 (1.5) | 8 (1.2) |
| User intent shown by the interaction | 20 % | 10 (2.0) | 10 (2.0) | 6 (1.2) | 8 (1.6) |
| **Total** | **100 %** | 5.3 | 7.3 | **9.2** | 6.0 |

: Weighted decision matrix: identification at the terminal

**Decision: BLE with the smartphone.** It is the only option that the team can build on both platforms without a credential vendor: apps can open L2CAP channels on Android and iOS and run standard TLS over them [@androidL2cap; @appleL2cap], while phones as NFC credentials depend on card emulation and, on iPhones, on Apple Wallet and a vendor that works with Apple [@androidHce; @appleStudentId]. The ESP32 of the terminal already contains BLE, so no reader is needed. The weakness of BLE, that proximity alone does not show intent [@ho2016smartlocks], is addressed by an explicit tap in the app for every check-in and check-out.

## Terminal Connectivity: Online or Offline

The terminal must decide on the spot whether it may open. It can either ask the backend over a network, or decide alone with data that it can verify.

| Criterion | Weight | Online terminal (Wi-Fi) | Offline terminal with signed data | Online with offline fallback |
|---|---|---|---|---|
| Works without a network at the door | 25 % | 2 (0.5) | 10 (2.5) | 8 (2.0) |
| Small attack surface of the terminal | 15 % | 4 (0.6) | 10 (1.5) | 4 (0.6) |
| Immediate revocation of access | 15 % | 10 (1.5) | 4 (0.6) | 8 (1.2) |
| Complete record of all events | 20 % | 6 (1.2) | 8 (1.6) | 8 (1.6) |
| Implementation effort | 25 % | 8 (2.0) | 4 (1.0) | 2 (0.5) |
| **Total** | **100 %** | 5.8 | **7.2** | 5.9 |

: Weighted decision matrix: connectivity of the terminal

**Decision: offline terminal with signed data.** A compartment in a basement or a cupboard often has no reliable Wi-Fi, and every network connection is another attack surface. The terminal therefore never talks to the backend. Instead, the smartphone, which is online anyway, carries signed data in both directions. This follows the recommendation of Ho et al. to let every honest phone bring the latest state to the lock and to let the lock keep its own record [@ho2016smartlocks]; commercial systems such as Salto KS also let the lock decide with locally stored data [@saltoOffline]. The hybrid variant was rejected because it combines the attack surface of the online terminal with the effort of the offline one. The price of this decision is delayed revocation (see the risks below).

![Solution concept: the backend and the terminal never communicate directly. The smartphone carries signed objects in both directions and cannot change them.](../assets/concept/solution-concept.png){#fig-solution-concept width=100%}

Every party signs what it is responsible for, and every receiver checks the signature with a public key it already knows:

1. Shortly before the booking, the backend issues a **ticket** for this booking, terminal and device and signs it.
2. At the terminal, the app presents the ticket and signs a fresh random challenge with its **device key**, which never leaves the phone's secure hardware. A copied ticket is useless on another phone.
3. The terminal checks everything offline, stores a **receipt** signed with its own key and only then moves the latch.
4. The app uploads the receipt. The backend updates the booking and later calculates the invoice from the recorded times.

This concept answers the three sub-questions of Chapter 1: copied or repeated messages are prevented by short-lived, single-use tickets and a fresh challenge; the start and end of the use are recorded by the terminal itself at the moment of the event; and the invoice is calculated from these signed receipts, which neither the user nor a modified app can change.

## Security Concept

### Secure Channel between Phone and Terminal

Chapter 2 showed that the security of the BLE link itself can be downgraded [@antonioli2020knob; @zhang2020breaking] and that many apps do not protect their BLE data themselves [@sivakumaran2019ble].

| Criterion | Weight | BLE pairing | Own encryption over GATT | TLS over an L2CAP channel |
|---|---|---|---|---|
| Known weaknesses and attacks | 35 % | 4 (1.4) | 6 (2.1) | 10 (3.5) |
| Standard that can be reviewed | 20 % | 8 (1.6) | 2 (0.4) | 10 (2.0) |
| Terminal authenticated against the backend's key | 20 % | 2 (0.4) | 10 (2.0) | 10 (2.0) |
| Implementation effort | 15 % | 8 (1.2) | 4 (0.6) | 6 (0.9) |
| Support on Android, iOS and the ESP32 | 10 % | 8 (0.8) | 10 (1.0) | 8 (0.8) |
| **Total** | **100 %** | 5.4 | 6.1 | **9.2** |

: Weighted decision matrix: secure channel between phone and terminal

**Decision: TLS over an L2CAP channel.** BLE pairing does not authenticate the terminal against a key known to the backend and is vulnerable to downgrades. The team first designed its own encryption with an elliptic-curve key exchange and AES-GCM over GATT characteristics (decision D-S9 in the protocol). It was replaced by standard TLS [@rfc8446; @rfc5246] (D-S16), because a self-made construction is hard to get right and hard to review. The app accepts the terminal only if its key matches the key that the backend sent with the ticket.

### Cryptographic Building Blocks

The remaining security decisions were made by comparing a few established options:

| Question | Alternatives | Decision and reason |
|---|---|---|
| Signature algorithm | ECDSA P-256, Ed25519, RSA | **ECDSA P-256.** Supported by the Android Keystore and the Secure Enclave of Apple devices, so the device key can stay in secure hardware [@androidKeystore; @appleSecureEnclave], and by the Java and ESP32 libraries. RSA keys and signatures are larger. |
| Format of tickets and terminal updates | Own binary format; JSON Web Signature | **JWS with ES256** [@rfc7515; @rfc7518]. Standard libraries exist in Java and Kotlin, and the format is easy to inspect during development. |
| TLS version | TLS 1.3; TLS 1.2 | **TLS 1.3 preferred, restricted TLS 1.2 profile allowed** (D-S19). The TLS library available for the terminal offers no TLS 1.3 server, so the prototype uses TLS 1.2 with modern ciphers only. |
| Password storage | bcrypt; Argon2id | **Argon2id**, as recommended by OWASP [@owaspPasswordStorage; @rfc9106]. |
| Sessions of web and mobile app | Server sessions; JWT access tokens with refresh tokens | **Short-lived JWT access tokens (15 min) with rotating refresh tokens (7 days)** [@rfc7519]. One stateless API serves the browser and the app; a reused refresh token revokes all sessions of the user. |

: Cryptographic building blocks

## System Architecture

The system consists of five components: the backend as the central authority with a PostgreSQL database, a web app for booking and administration, a mobile app as the user's key and courier, and the offline door terminal. Web and mobile app use a REST API over HTTPS; the mobile app and the terminal communicate over BLE. The structure of the backend was the first architectural question.

| Criterion | Weight | Layered monolith | Modular monolith | Microservices |
|---|---|---|---|---|
| Operating effort (deployment, monitoring) | 25 % | 10 (2.5) | 10 (2.5) | 2 (0.5) |
| Clear boundaries between the domains | 25 % | 4 (1.0) | 10 (2.5) | 10 (2.5) |
| Consistency in one transaction | 20 % | 10 (2.0) | 10 (2.0) | 4 (0.8) |
| Fit for a small team and one semester | 20 % | 8 (1.6) | 8 (1.6) | 2 (0.4) |
| Independent scaling and deployment | 10 % | 2 (0.2) | 2 (0.2) | 10 (1.0) |
| **Total** | **100 %** | 7.3 | **8.8** | 5.2 |

: Weighted decision matrix: structure of the backend

**Decision: modular monolith.** A classic layered monolith is simple to run, but its domains (users, bookings, tickets, invoices) grow into each other. Microservices give clear boundaries and independent scaling, but need several deployments, distributed transactions and more operating effort than a team of four can afford in one semester, and the prototype has no scaling requirement. A modular monolith keeps one deployment and one transaction, and its module boundaries can be checked automatically by tests. The structure was defined in the spikes T-004 and T-009.

## Technology Selection

### Backend Framework

The assignment suggests Java with Spring Boot, Node.js and ASP.NET. The spike T-008 compared six frameworks on five criteria; the matrix converts this evaluation into scores.

| Criterion | Weight | Spring Boot | Quarkus | Micronaut | Javalin | ASP.NET Core | NestJS |
|---|---|---|---|---|---|---|---|
| Language known by the team | 25 % | 10 (2.5) | 10 (2.5) | 10 (2.5) | 10 (2.5) | 2 (0.5) | 2 (0.5) |
| Built-in security | 25 % | 10 (2.5) | 10 (2.5) | 10 (2.5) | 2 (0.5) | 10 (2.5) | 6 (1.5) |
| Database support | 15 % | 10 (1.5) | 10 (1.5) | 10 (1.5) | 4 (0.6) | 10 (1.5) | 10 (1.5) |
| Learning resources and community | 20 % | 10 (2.0) | 6 (1.2) | 4 (0.8) | 6 (1.2) | 10 (2.0) | 10 (2.0) |
| Required libraries (PDF, Swiss QR bill) | 15 % | 10 (1.5) | 10 (1.5) | 10 (1.5) | 10 (1.5) | 10 (1.5) | 10 (1.5) |
| **Total** | **100 %** | **10.0** | 9.2 | 8.8 | 6.3 | 8.0 | 7.0 |

: Weighted decision matrix: backend framework

**Decision: Spring Boot.** It is the only option that fulfils all criteria well. Most security requirements (password hashing, roles, JWT) are covered by Spring Security instead of own code. Quarkus and Micronaut start faster and use less memory, which does not matter for a single backend instance. ASP.NET Core and NestJS would have required a new language.

### Database

The assignment suggests PostgreSQL or MySQL.

| Criterion | Weight | PostgreSQL | MySQL |
|---|---|---|---|
| Overlapping bookings rejected by the database | 35 % | 10 (3.5) | 4 (1.4) |
| Support in Spring, Flyway and Testcontainers | 25 % | 10 (2.5) | 10 (2.5) |
| JSON columns for calculations and receipts | 10 % | 10 (1.0) | 8 (0.8) |
| Managed hosting on Railway | 15 % | 10 (1.5) | 10 (1.5) |
| Learning resources | 15 % | 10 (1.5) | 10 (1.5) |
| **Total** | **100 %** | **10.0** | 7.7 |

: Weighted decision matrix: database

**Decision: PostgreSQL.** The decisive criterion is that PostgreSQL can reject overlapping bookings for the same resource with an exclusion constraint on time ranges [@postgresExclusion]. This protects the most important rule of a booking system even under concurrent requests, without locks in the application. MySQL has no comparable constraint. The spike T-013 also decided against database triggers, because they hide business logic and are hard to test; all other rules are therefore checked in the backend.

### Web Frontend

The assignment suggests React, Angular or Flutter.

| Criterion | Weight | React | Angular | Flutter Web |
|---|---|---|---|---|
| Accessible ready-made components | 25 % | 10 (2.5) | 8 (2.0) | 4 (1.0) |
| Learning effort | 25 % | 8 (2.0) | 4 (1.0) | 6 (1.5) |
| Ecosystem and community | 20 % | 10 (2.0) | 8 (1.6) | 6 (1.2) |
| Testing with a mocked API | 15 % | 10 (1.5) | 8 (1.2) | 6 (0.9) |
| Static hosting, small download | 15 % | 8 (1.2) | 8 (1.2) | 4 (0.6) |
| **Total** | **100 %** | **9.2** | 7.0 | 5.2 |

: Weighted decision matrix: web frontend

**Decision: React with TypeScript.** React has the largest ecosystem, and accessible ready-made components (dialogs, menus, forms) are available as open source. Its learning effort is lower than Angular's, and the app can be tested against a mocked API. Flutter Web draws the interface on a canvas, which makes accessibility and a small download harder. The web app is a static single-page application that a simple web server can deliver.

### Mobile App

The mobile app needs direct access to BLE L2CAP channels and to the phone's secure key storage, and it implements the same protocol on Android and iOS.

| Criterion | Weight | Two native apps | Kotlin Multiplatform with native UI | Flutter | React Native |
|---|---|---|---|---|---|
| Direct use of BLE L2CAP and secure key storage | 30 % | 10 (3.0) | 10 (3.0) | 6 (1.8) | 6 (1.8) |
| Protocol logic written once | 25 % | 2 (0.5) | 10 (2.5) | 10 (2.5) | 10 (2.5) |
| Native user interface | 15 % | 10 (1.5) | 10 (1.5) | 8 (1.2) | 6 (0.9) |
| Language close to the team's Java | 15 % | 6 (0.9) | 8 (1.2) | 4 (0.6) | 4 (0.6) |
| Maturity of the platform | 15 % | 10 (1.5) | 8 (1.2) | 10 (1.5) | 8 (1.2) |
| **Total** | **100 %** | 7.4 | **9.4** | 7.6 | 7.0 |

: Weighted decision matrix: mobile app

**Decision: Kotlin Multiplatform core with native user interfaces** (Jetpack Compose, SwiftUI). The protocol, ticket and session logic is written once in Kotlin, a language close to the team's Java. BLE, the key storage and the user interface stay native, so they use the platform APIs directly instead of plugins. Kotlin Multiplatform has been stable since November 2023 [@jetbrainsKmpStable]. The architecture was defined in the spike T-002.

## Terminal Hardware and Firmware

### Hardware

The terminal must exchange data over BLE, store keys and receipts, know the time without a network, move a latch, detect whether the door is closed and give feedback with light and sound, within the budget of CHF 200. Nobody in the team had programmed hardware before, so documentation and examples were important. The spike T-015 compared four boards ([hardware selection](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/selection.md)).

| Criterion | Weight | Arduino Nano ESP32 | ESP32-S3-DevKitC-1 | M5Stack Atom Lite | Raspberry Pi Zero 2 W |
|---|---|---|---|---|---|
| Documentation and examples for beginners | 25 % | 10 (2.5) | 8 (2.0) | 6 (1.5) | 8 (2.0) |
| Free pins for our parts | 20 % | 8 (1.6) | 10 (2.0) | 4 (0.8) | 8 (1.6) |
| Size in a compact box | 15 % | 10 (1.5) | 6 (0.9) | 10 (1.5) | 8 (1.2) |
| Price and delivery time | 15 % | 10 (1.5) | 4 (0.6) | 8 (1.2) | 6 (0.9) |
| No operating system to maintain | 15 % | 10 (1.5) | 10 (1.5) | 10 (1.5) | 2 (0.3) |
| Memory for keys and receipts | 10 % | 10 (1.0) | 8 (0.8) | 6 (0.6) | 10 (1.0) |
| **Total** | **100 %** | **9.6** | 7.8 | 7.1 | 7.0 |

: Weighted decision matrix: terminal board

**Decision: Arduino Nano ESP32.** It covers all requirements on a small board, costs CHF 19.50 and was available at short notice. The ESP32-S3-DevKitC offers more pins but cost about twice as much and would have arrived later; the M5Stack Atom Lite has too few free pins; the Raspberry Pi Zero 2 W would need an operating system on a microSD card. The other parts were chosen as common modules with Arduino libraries: a servo as latch, a reed contact for the door, a battery-backed DS3231 real-time clock (because the terminal must check ticket times without a network), and the board's RGB LED and a buzzer for feedback.

### Firmware Framework

The spike T-047 compared three ways to program the board. This matrix was created during the spike ([firmware stack](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/firmware-stack.md)).

| Criterion | Weight | Arduino framework | ESP-IDF | MicroPython |
|---|---|---|---|---|
| Official support and examples | 30 % | 10 (3.0) | 5 (1.5) | 7 (2.1) |
| Learning effort | 30 % | 8 (2.4) | 3 (0.9) | 8 (2.4) |
| Libraries for our parts | 20 % | 10 (2.0) | 7 (1.4) | 6 (1.2) |
| BLE support | 20 % | 8 (1.6) | 10 (2.0) | 7 (1.4) |
| **Total** | **100 %** | **9.0** | 5.8 | 7.1 |

: Decision matrix of spike T-047: firmware framework

**Decision: C++ with the Arduino framework.** It offers official support for the board, ready libraries for all parts and the lowest learning effort. ESP-IDF gives more control over BLE but would only have won if BLE alone counted for more than 60 %.

## Booking Lifecycle

The booking is the central object of the system. Its status changes only through clearly defined events: actions of the user before the start, signed receipts from the terminal and a scheduled job in the backend.

![Booking lifecycle. Receipts from the terminal drive the status; NO_SHOW and COMPLETED lead to an invoice.](../assets/concept/booking-lifecycle.png){#fig-booking-lifecycle width=100%}

| Status | Meaning |
|---|---|
| `BOOKED` | The resource is reserved. The booking can be extended or cancelled until 10 minutes before the start. |
| `CANCELLED` | Cancelled by the user or an admin, or because the resource was deactivated. The slot is free again. |
| `CHECKED_IN` | The terminal has confirmed the check-in with a signed receipt. |
| `NO_SHOW` | Nobody checked in before the booking ended. The resource was blocked but not used, so 50 % of the booked price is charged. |
| `COMPLETED` | The use has ended by check-out, by an automatic end at the terminal, or because no end was reported 24 hours after the booking end. |

: Status of a booking

**Why `NO_SHOW` exists and when it is set.** A reserved slot that is not used blocks the resource for others. The reduced fee discourages reservations "just in case". The backend sets `NO_SHOW` only after the **end** of the booking, not shortly after the start, because the terminal is offline: a check-in may already have happened while its receipt has not reached the backend yet. If such a receipt arrives later, the booking changes from `NO_SHOW` to `CHECKED_IN`. For the same reason, bookings can only be changed until 10 minutes before the start, when the check-in window opens.

## Development of the Concept

The concept was refined during the project, mainly in the BLE protocol. Each change is recorded in the decision log of the protocol:

- **Secure channel (D-S9 → D-S16).** The own encryption over GATT was replaced by standard TLS over an L2CAP channel.
- **Check-out (D-S1).** A separate ticket for the check-out was dropped. The terminal knows the active loan and only requires the same device key, so equipment can always be returned, even without a network.
- **Offline phone (D-S13).** Fetching tickets in advance for a phone without a network was dropped. The phone is online in normal use; only the terminal is offline.
- **Forgotten check-out (D-S7).** First, an overdue loan was to end only at the next check-in. To free the compartment reliably, the terminal now ends it by itself 15 minutes after the booking end.

## Previous Investigations

The decisions above are based on spikes, short investigations that reduce the risk of a technical decision (see Chapter 4), and on the decision log of the BLE protocol.

| Spike | Topic | Result documented in |
|---|---|---|
| T-001 | Initial database model | [Data model](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/data-model.md) |
| T-002 | Mobile application architecture | [Mobile architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/mobile.md) |
| T-003 | BLE communication flow | [BLE protocol](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/ble/protocol.md) and its [decision log](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/old/api/ble-protocol.md) |
| T-004, T-009 | Backend and REST architecture, class model | [Backend architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/backend.md) |
| T-008 | Backend framework | This chapter, backend framework |
| T-010 | Backend test concept | [Backend architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/backend.md), testing |
| T-013 | Database triggers | This chapter, database |
| T-014 | Database container setup | [Deployment architecture](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/architecture/deployment.md) |
| T-015 | Terminal hardware | [Hardware selection](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/selection.md) |
| T-016 | Terminal module architecture | [Terminal documentation](https://github.com/thomas-sartini/ble-booking-system/blob/main/terminal/README.md) |
| T-047 | Firmware framework and BLE library | [Firmware stack](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/hardware/firmware-stack.md) |
| T-069 | BLE advertising and discovery | [Advertising and discovery](https://github.com/thomas-sartini/ble-booking-system/blob/main/docs/specs/ble/advertising-and-discovery.md) |

: Spikes and where their results are documented

## Answers to the Questions of Chapter 2

| Question from Chapter 2 | Answer of the project |
|---|---|
| How can booking, handover and billing be linked without staff? | Signed tickets bind the access to a booking; signed receipts record the use; the invoice is calculated from the receipts. |
| Which wireless technology suits a phone as the key to a lending box? | BLE, see the evaluation above. |
| How is the connection protected if BLE pairing is not enough? | TLS over an L2CAP channel, with the terminal's key pinned by the app. |
| How can an access be proved so that a copied or recorded message cannot be used again? | Short-lived, single-use tickets bound to one device key, and a fresh challenge per connection. |
| How is the key of a user protected on the phone? | The device key is created in the Android Keystore or the Secure Enclave and cannot be exported. |
| How is the risk of relay attacks handled without secure distance measurement? | Every action requires a tap in the app; full relay protection is an accepted residual risk. |
| How does an offline lock learn about revocations, and how are its events kept? | Tickets are valid for at most 30 minutes; receipts stay on the terminal until a signed acknowledgement from the backend arrives. |
| How does the user show that the door should open? | By starting check-in or check-out in the app. |
| How is a repeated message handled? | Every operation has an ID chosen by the app, and every receipt an event number; repeated messages return the original result. |

: Answers to the questions raised in Chapter 2

## Risks, Mitigations and Residual Risks

The team identified the following risks early in the project. For each, the table separates the risk, the measure taken and the risk that remains and is accepted for the prototype.

| Identified risk | Mitigation | Accepted residual risk |
|---|---|---|
| TLS does not fit on the microcontroller | Spike on the firmware stack; restricted TLS 1.2 profile with modern ciphers | No TLS 1.3 and no binding of the proof to the TLS channel; a live proof could be forwarded within 10 seconds |
| L2CAP channels behave differently on Android and iOS | Early tests on both platforms; shared protocol core | – |
| The terminal has no reliable time without a network | Battery-backed real-time clock, corrected by signed time from the backend | After a total power loss, check-ins are refused until the terminal is set up again |
| A blocked device keeps access at the offline terminal | Tickets valid for at most 30 minutes; no new tickets for blocked devices | A ticket issued before the block can still be used until it expires |
| A forgotten check-out blocks the compartment | Automatic end 15 minutes after the booking end; fee for a missing check-out | If the door stays open, the terminal can only warn |
| Relay attacks forward the signal of a distant phone [@nccgroup2022relay; @staat2022relay] | Explicit tap in the app for every action | No secure distance measurement; relay attacks remain possible |
| A phone carries receipts of other users | Receipts contain no names and are not shown in the app | A phone sees identifiers of other users' receipts |
| Physical access to the terminal | Keys stored only on the terminal; terminal can be marked as removed | Without flash encryption, the terminal's key could be read |
| Changes to a booking after an offline check-in | Changes only until 10 minutes before the start; `NO_SHOW` only after the end | – |

: Risks, mitigations and accepted residual risks
