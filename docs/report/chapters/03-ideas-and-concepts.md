# Ideas and Concepts

This chapter describes how the team intends to reach the objectives from Chapter 1: how the scope was defined, which solution ideas were considered, which concept was chosen and why, and where the main problem points were expected. The implemented architecture and the outcome of the open questions are described in Chapter 5.

## Scope of the Solution

The assignment leaves several choices to the team. Based on the findings in Chapter 2, the team defined the scope as follows:

| Option in the assignment | Decision | Reason |
|---|---|---|
| Identification with NFC or BLE | BLE with the smartphone | Every user already has a phone with secure key storage, so no cards or readers are needed. L2CAP channels allow standard TLS over BLE on Android and iOS [@androidL2cap; @appleL2cap]. |
| Mobile app (optional) | Implemented | The phone is the user's key at the terminal; without an app, BLE identification is not possible. |
| Registration of new users | By invitation from an admin | Only members of the university may borrow equipment. |
| QR code, statistics dashboard, multi-factor authentication (optional) | Not part of the prototype | They do not contribute to the research question. |

: Scope decisions

## Initial Solution Ideas

The central question was how the terminal at the compartment knows whether it may open. Three approaches were compared:

| Approach | Advantages | Disadvantages |
|---|---|---|
| **A. Online terminal:** the terminal asks the backend over Wi-Fi | Simple; access can be revoked immediately | Needs a network at every compartment; the terminal becomes an attack surface on the network |
| **B. Static credential:** PIN, QR code or card checked by the terminal | Simple hardware | A credential can be shared or copied; it is not bound to a booking or a person |
| **C. Offline terminal with signed data:** the phone carries signed tickets and receipts | Works without a network at the door; every message is signed and bound to one booking and device | Revocation is delayed; the terminal needs its own clock and storage |

: Approaches for access control at the terminal

The team chose **approach C**. It follows the recommendation of Ho et al. to let every phone that connects bring the latest state to the lock, and to let the lock keep its own record [@ho2016smartlocks]; commercial systems such as Salto KS also let the lock decide with locally stored data [@saltoOffline]. The idea is to **move trust instead of data**: every party signs what it is responsible for, and every receiver checks the signature with a public key it already knows.

![Solution concept: the backend and the terminal never communicate directly. The smartphone carries signed objects in both directions and cannot change them.](../assets/concept/solution-concept.png){#fig-solution-concept width=100%}

This concept answers the three sub-questions of Chapter 1:

1. **Copied or repeated messages** are prevented by tickets that are signed by the backend, valid only for a short time and usable only once, and by a fresh challenge that the phone must sign with its own device key. A copied ticket is useless on another phone. All messages run inside TLS.
2. **Start and end of the use** are recorded by the terminal itself at the moment of the event, as receipts signed with the terminal's key. The terminal stores a receipt before it moves the latch, so no action happens without a record.
3. **The invoice** is calculated by the backend from the times in these receipts. Because the receipts are signed by the terminal, neither the user nor a modified app can shorten the recorded usage.

## Rough System Architecture

The system consists of five components: a backend as the central authority with a PostgreSQL database, a web app for booking and administration, a mobile app as the user's key and courier, and the door terminal. Web and mobile app use a REST API over HTTPS; the mobile app and the terminal communicate over BLE. For the main parts, the following alternatives were considered:

| Question | Alternatives | Decision and reason |
|---|---|---|
| Structure of the backend | Microservices; layered monolith; modular monolith | **Modular monolith:** clear separation of the domains without the operational effort of several services and distributed transactions |
| Backend framework | Spring Boot, Quarkus, ASP.NET Core, NestJS | **Spring Boot:** known language, security functions included, libraries for PDF invoices and the Swiss QR bill |
| Mobile app | Two native apps; cross-platform UI; shared core with native UI | **Kotlin Multiplatform core with native UI:** protocol logic written once, BLE and key storage native on each platform [@jetbrainsKmpStable] |
| Consistency of bookings | Checks in the application only; database rules | **Database rules:** overlapping bookings and duplicate receipts are rejected by the database, even under concurrent requests |

: Architecture alternatives

The **terminal** is planned as a microcontroller with BLE (Arduino Nano ESP32), a servo as latch, a contact that reports whether the door is closed, a battery-backed real-time clock and an LED and buzzer for feedback. The clock is needed because the terminal must check ticket times without a network.

The **booking** is the central object. Its status changes only through clearly defined events: actions of the user before the start, receipts from the terminal, and a scheduled job for bookings that did not run to the end.

![Booking lifecycle. Receipts from the terminal drive the status; NO_SHOW and COMPLETED lead to an invoice.](../assets/concept/booking-lifecycle.png){#fig-booking-lifecycle width=100%}

## Development of the Concept

The concept was refined during the project, mainly in the BLE protocol:

- **Secure channel.** The first draft used the BLE characteristics (GATT) with an own key exchange and encryption. Because the security of BLE itself can be weakened by downgrade attacks [@antonioli2020knob; @zhang2020breaking] and self-made cryptography is hard to review, it was replaced by standard TLS [@rfc8446; @rfc5246] over an L2CAP channel. The terminal is identified by its public key, which the app receives from the backend.
- **Check-out.** A separate ticket for the check-out was dropped. The terminal knows the active loan and only requires the same device key, so equipment can always be returned, even without a network.
- **Offline phone.** Fetching tickets in advance for a phone without network was dropped. The phone is online in normal use; only the terminal is offline.
- **Forgotten check-out.** First, an overdue loan was to end only at the next check-in. To free the compartment reliably, the terminal now ends it by itself 15 minutes after the booking end.

## Problem Points and Risks

The following points were expected to be difficult or risky. They were clarified with spikes or accepted as known limits; the results are described in Chapters 5 and 6.

| Problem point | Why it is critical | Approach |
|---|---|---|
| TLS on a microcontroller | Memory and library support on the ESP32 are limited | Spike on the firmware stack; restricted TLS profile if needed |
| L2CAP channels on Android and iOS | Platform support differs | Early test on both platforms |
| Time without a network | Ticket validity depends on the terminal's clock | Battery-backed clock, corrected by signed time from the backend |
| Revocation at an offline terminal | A blocked phone could still use an old ticket | Tickets valid for at most 30 minutes |
| Forgotten check-out | The compartment stays blocked, the use is not billed correctly | Automatic end at the terminal, fee for a missing check-out |
| Relay attacks | An attacker could forward the radio signal of a distant phone [@nccgroup2022relay] | Check-in and check-out only start with an explicit tap in the app; full protection out of scope |
| Receipts of other users | A phone carries receipts of other users to the backend | Receipts contain no names and are not shown in the app; accepted for the prototype |
| Physical access to the terminal | Without flash encryption, its key could be read | Accepted for the prototype; required for production |

: Problem points and risks
