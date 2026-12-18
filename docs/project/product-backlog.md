# Product Backlog

This document describes how the work on the BLE Booking System is organized: the ID rules, the epics, and how user stories, enablers, tasks and spikes relate to them. The epics refer to the [requirements](requirements.md).

| Item | ID | Maintained in |
|---|---|---|
| Epic | `EP-XX` | This document |
| User story | `US-XX.YY` | A GitHub issue, listed in this document with a link |
| Enabler | `EN-XX.YY` | [GitHub issues with the `enabler` label](https://github.com/thomas-sartini/ble-booking-system/issues?q=is%3Aissue%20label%3Aenabler) |
| Task | `T-XXX` | [GitHub issues](https://github.com/thomas-sartini/ble-booking-system/issues) |
| Spike | `T-XXX` with `[Spike]` | [GitHub issues with the `spike` label](https://github.com/thomas-sartini/ble-booking-system/issues?q=is%3Aissue%20label%3Aspike) |

```text
Epic
│
├── User Story
│   └── Task / Spike
│
└── Enabler
    └── Task / Spike
```

Tasks and spikes may reference an epic directly when no more specific parent is appropriate. Sprints are GitHub [milestones](https://github.com/thomas-sartini/ble-booking-system/milestones). The rules for writing issues are in the [issue convention](../../.github/issue-convention.md).

## ID Rules

The following ID formats and numbering rules are used across the project.

- Requirement IDs:
  - Functional requirements: `FR-XX.XX`
  - Non-functional requirements: `NFR-XX.XX`

- Expected result IDs:
  - `ER-XX`

- Epic IDs:
  - `EP-XX`
  - Epic IDs are assigned sequentially.

- User Story IDs:
  - `US-XX.YY`
  - `XX` identifies the parent Epic.
  - `YY` is assigned sequentially within that Epic.

- Enabler IDs:
  - `EN-XX.YY`
  - `XX` identifies the parent Epic.
  - `YY` is assigned sequentially within that Epic.
  - Enablers represent technical outcomes that support current or future product functionality.

- Task and Spike IDs:
  - `T-XXX`
  - Tasks and Spikes share one globally unique sequential number range.
  - A Spike uses the same `T-XXX` identifier and is additionally marked with `[Spike]` in the GitHub Issue title.
  - Example Task: `T-015 Create initial database migration`
  - Example Spike: `T-016 [Spike] Evaluate database triggers`
  - The project task ID is independent from the GitHub Issue number.

- ID assignment rules:
  - IDs are assigned sequentially within their respective numbering scheme.
  - An assigned ID is never reused.
  - Closing, cancelling, superseding, or deleting an item does not make its ID available again.
  - Moving a Task or Spike to another parent does not change its `T-XXX` ID.
  - User Story and Enabler IDs retain their original ID once assigned.

---

## Epics

| Epic ID | Title | Description and intended outcome | Requirement IDs | Status |
|:--|:--|:--|:--|:--|
| EP-01 | Accounts and Access Management | Provide secure account creation, authentication, session management, role management, and role-based authorization for Students, Staff, and Admins. | FR-01.01–FR-01.07, NFR-01.01, NFR-01.02, NFR-01.05 | closed |
| EP-02 | Resource Discovery and Booking | Allow authorized users to discover resources, inspect availability, create and manage bookings, and ensure booking conflicts and role restrictions are correctly enforced. | FR-02.01, FR-03.01–FR-03.05, FR-04.01–FR-04.05 | closed |
| EP-03 | Mobile and BLE Resource Access | Enable users to use the mobile application and BLE terminal communication for secure resource access, check-in, check-out, offline operation, and synchronization. | FR-02.02, FR-02.03, FR-05.01–FR-05.06, NFR-01.03, NFR-01.04 | closed |
| EP-04 | Billing and Invoicing | Calculate usage costs, generate traceable PDF invoices, and manage invoice and payment status. | FR-06.01–FR-06.05 | closed |
| EP-05 | Notifications and Audit Trail | Notify users about relevant system events and provide a secure, traceable audit trail for administrative and security-relevant actions. | FR-07.01–FR-07.04 | closed |
| EP-06 | Security and System Foundations | Establish cross-cutting security controls and technical foundations required by the web app, mobile app, backend, terminal, and stored data. | NFR-01.01–NFR-01.05 | closed |

Status on 2026-12-18. An epic is closed when all its user stories are closed and its requirements are met in the code, apart from the documented [known limitations](requirements.md#known-limitations).

---

## User Stories

User Stories describe functionality or behavior that delivers value to a user or stakeholder.

A User Story should be sufficiently refined and scoped so that it can reasonably be completed within a single Sprint before it is selected for Sprint Planning.

### Sprint 4

| Story ID | Epic ID | Title | Description | Requirement IDs | Status |
|:--|:--|:--|:--|:--|:--|
| US-01.01 | EP-01 | [Sign in to the Web application](https://github.com/thomas-sartini/ble-booking-system/issues/64) | As a registered user, I want to sign in to the Web application using my username or email and password so that I can access the functionality authorized for my role. | FR-01.04 | closed |
| US-03.01 | EP-03 | [Sign in to the Mobile application](https://github.com/thomas-sartini/ble-booking-system/issues/69) | As a registered user, I want to sign in to the Mobile application using my credentials so that I can securely access the functionality available to my account without having to enter my password again for every session. | FR-01.06, FR-02.02 | closed |

### Sprint 5

| Story ID | Epic ID | Title | Description | Requirement IDs | Status |
|:--|:--|:--|:--|:--|:--|
| US-02.01 | EP-02 | [Browse Resources and Availability via Web](https://github.com/thomas-sartini/ble-booking-system/issues/99) | As a registered user (Student or Staff), I want to browse resources and view their available booking time slots through the Web application so that I can choose a suitable resource and time before making a reservation. | FR-02.01, FR-03.03, FR-01.07 | closed |
| US-02.02 | EP-02 | [Create Resource Bookings via Web](https://github.com/thomas-sartini/ble-booking-system/issues/103) | As a registered user (Student or Staff), I want to book an available resource for a selected time slot through the Web application so that I can reserve shared equipment or facilities when I need them. | FR-02.01, FR-03.03, FR-04.01, FR-04.02, FR-01.07, FR-07.01 | closed |
| US-02.03 | EP-02 | [View and Cancel Own Bookings via Web](https://github.com/thomas-sartini/ble-booking-system/issues/104) | As a registered user (Student or Staff), I want to view my existing bookings and cancel upcoming bookings through the Web application so that I can keep track of my reservations and release resources I no longer need. | FR-02.01, FR-04.03, FR-04.04, FR-04.05, FR-07.01, FR-01.07 | closed |
| US-03.02 | EP-03 | [View Personal Information in the Mobile Application](https://github.com/thomas-sartini/ble-booking-system/issues/115) | As a signed-in user, I want to see my personal information and a personalized welcome message in the Mobile application so that I can recognize the account I am currently using. | FR-02.02, NFR-01.05 | closed |
| US-03.03 | EP-03 | [View Own Bookings in the Mobile Application](https://github.com/thomas-sartini/ble-booking-system/issues/116) | As a signed-in user, I want to see my upcoming and active bookings in the Mobile application so that I can quickly check which resources I have reserved and when I can use them. | FR-02.02, FR-03.04, NFR-01.02, NFR-01.05 | closed |
| US-03.04 | EP-03 | [Discover Nearby BLE Terminals](https://github.com/thomas-sartini/ble-booking-system/issues/127) | As a signed-in Mobile user, I want to discover nearby BLE Booking System terminals so that I can find a terminal associated with a resource I want to use. | FR-05.01, FR-05.05 | closed |
| US-03.05 | EP-03 | [Connect to a BLE Terminal](https://github.com/thomas-sartini/ble-booking-system/issues/128) | As a signed-in Mobile user, I want to select a discovered BLE Booking System terminal and establish a BLE connection so that my Mobile application is ready to communicate with that terminal. | FR-05.01, FR-05.05 | closed |

### Sprint 6

| Story ID | Epic ID | Title | Description | Requirement IDs | Status |
|:--|:--|:--|:--|:--|:--|
| US-03.06 | EP-03 | [Obtain Secure Check-In Ticket](https://github.com/thomas-sartini/ble-booking-system/issues/156) | As a signed-in Mobile user, I want Android and iOS to request a device-bound check-in ticket from the backend while online, so that I can securely authenticate to the associated BLE terminal, which itself has no Internet connection. | FR-02.02, FR-05.01, FR-05.05, NFR-01.03, NFR-01.04, NFR-01.05 | closed |
| US-03.07 | EP-03 | [Securely Check In via BLE](https://github.com/thomas-sartini/ble-booking-system/issues/162) | As a signed-in Mobile user with Internet connectivity, I want to check in securely at my booked terminal over BLE, even though the terminal itself has no direct backend connection. | FR-02.02, FR-05.01, FR-05.02, FR-05.03, FR-05.05, NFR-01.03, NFR-01.04, NFR-01.05 | closed |
| US-03.08 | EP-03 | [Securely Check Out via BLE](https://github.com/thomas-sartini/ble-booking-system/issues/172) | As a signed-in Mobile user with Internet connectivity, I want to check out securely via BLE at my resource's offline-capable terminal, so that the terminal records the return and locks the compartment. | FR-02.02, FR-05.02, FR-05.03, FR-05.04, FR-05.05, NFR-01.03, NFR-01.04, NFR-01.05 | closed |
| US-03.09 | EP-03 | [Synchronize Offline Terminal Events](https://github.com/thomas-sartini/ble-booking-system/issues/177) | As a signed-in Mobile user with Internet connectivity, I want the app to relay securely signed events between an offline terminal and the backend, so that check-in and check-out are reconciled without a direct terminal Internet connection. | FR-04.04, FR-05.02, FR-05.03, FR-05.04, FR-05.05, NFR-01.03, NFR-01.04, NFR-01.05 | closed |

### Sprint 7

| Story ID | Epic ID | Title | Description | Requirement IDs | Status |
|:--|:--|:--|:--|:--|:--|
| US-03.10 | EP-03 | [Handle Missing Check-Out and Automatic Locker Recovery](https://github.com/thomas-sartini/ble-booking-system/issues/217) | As a Mobile user, I want the locker to automatically complete an overdue loan and warn when its door is left open, so that a forgotten check-out does not prevent safe reuse of the resource. | FR-04.04, FR-05.02, FR-05.03, FR-05.04 | closed |
| US-03.11 | EP-03 | [Complete iOS Application Feature Parity](https://github.com/thomas-sartini/ble-booking-system/issues/274) | As an iOS user, I want the same in-scope mobile capabilities available on Android, so that I can use the BLE Booking System regardless of my mobile platform. | — | closed |
| US-03.12 | EP-03 | [Request Password Reset from Mobile](https://github.com/thomas-sartini/ble-booking-system/issues/275) | As a mobile user, I want to request a password reset from the Android or iOS login screen, so that I can receive a secure email link and set a new password on the existing Web page. | FR-01.05 | closed |
| US-04.01 | EP-02 | [Extend a Booking Before Its Start](https://github.com/thomas-sartini/ble-booking-system/issues/221) | As a booking owner, I want to extend the end time of my booking before its scheduled start, so that I can reserve the resource for longer when it is available. | FR-04.02, FR-04.03 | closed |
| US-04.02 | EP-02 | [Allow Administrative Booking Cancellation](https://github.com/thomas-sartini/ble-booking-system/issues/224) | As an Admin, I want to cancel a user's booking before the check-in window opens, so that I can handle administrative issues without compromising secure resource access. | FR-04.03, FR-04.04, FR-04.05 | closed |

Snapshot from GitHub: 2026-12-18. Includes all 18 existing user stories, all closed. Status reflects the GitHub issue state.

US-04.01 and US-04.02 refer to EP-02 in their source issues. Their original IDs are preserved.

---

## Enablers, Tasks and Spikes

Technical Enablers, Tasks, and Spikes are created and managed only as GitHub Issues and are not duplicated in this file.

### Enablers

An Enabler represents a concrete technical outcome required to support current or future product functionality.

Each Enabler shall:

- use an `EN-XX.YY` ID,
- reference its parent Epic,
- define a clear and verifiable technical outcome,
- be scoped so that it can reasonably be completed within a Sprint.

### Tasks

A Task represents concrete implementation or engineering work that is sufficiently understood to be carried out directly.

Each Task shall:

- use a globally unique `T-XXX` ID,
- reference its parent User Story or Enabler when applicable,
- otherwise reference the relevant Epic,
- contribute directly to the completion of its related backlog item,
- define clear completion criteria.

### Spikes

A Spike represents time-boxed research, investigation, or technical exploration used to reduce uncertainty before implementation.

Each Spike shall:

- use a globally unique `T-XXX` ID from the same numbering sequence as normal Tasks,
- include `[Spike]` in the GitHub Issue title,
- reference its parent User Story or Enabler when applicable,
- otherwise reference the relevant Epic,
- define the specific question or uncertainty to be investigated,
- produce a documented conclusion, decision, model, or recommendation.

Tasks and Spikes share the same global `T-XXX` numbering sequence. Assigned IDs are never reused.

Do not maintain a duplicate list of Enablers, Tasks, or Spikes in this file.
