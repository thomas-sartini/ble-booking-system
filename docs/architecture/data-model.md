# Data Model

The backend stores all central data in one PostgreSQL database. The schema is created and changed only by versioned Flyway migrations; at startup, Hibernate checks that the entities match the schema and does not change it. This document describes the entities, their relationships and the constraints that protect the business rules.

## Entity relationship diagram

```mermaid
erDiagram
    USER ||--o{ BOOKING : makes
    USER ||--o{ DEVICE : registers
    USER ||--o{ INVOICE : receives
    USER ||--o{ REFRESH_TOKEN : has
    USER ||--o{ ONE_TIME_TOKEN : has
    USER ||--o{ AUDIT_LOG : "acts in"
    USER ||--o{ INVITATION : creates
    RESOURCE ||--o{ AVAILABILITY : "is open in"
    RESOURCE ||--o{ BOOKING : "is booked by"
    RESOURCE ||--o{ TERMINAL : "is guarded by"
    BOOKING ||--o| INVOICE : "is billed by"
    BOOKING ||--o{ RECEIPT : "is confirmed by"
    TERMINAL ||--o{ RECEIPT : signs

    USER {
        bigint id PK
        string email UK
        string password_hash
        string role
        string status
        int failed_attempts
        timestamptz locked_until
    }
    RESOURCE {
        bigint id PK
        string name
        string type
        decimal price_per_hour
        string status
    }
    AVAILABILITY {
        bigint id PK
        bigint resource_id FK
        smallint day_of_week
        time start_time
        time end_time
        string permitted_role
    }
    TERMINAL {
        bigint id PK
        bigint resource_id FK
        string public_key
        string status
    }
    BOOKING {
        bigint id PK
        bigint user_id FK
        bigint resource_id FK
        timestamptz start_time
        timestamptz end_time
        string status
        decimal locked_price
        timestamptz actual_start
        timestamptz actual_end
        string end_reason
    }
    DEVICE {
        bigint id PK
        bigint user_id FK
        string key_id UK
        string public_key
        timestamptz revoked_at
    }
    RECEIPT {
        uuid id PK
        bigint booking_id FK
        bigint terminal_id FK
        bigint event_number
        string type
        timestamptz receipt_time
        string device_key_id
        jsonb raw
        string conflict_reason
    }
    INVOICE {
        bigint id PK
        string invoice_number UK
        bigint booking_id FK
        bigint user_id FK
        decimal final_price
        string status
        date due_date
        jsonb calculation_json
        bytea pdf_data
    }
```

Only the most important columns are shown. Technical tables (Flyway history, the event publication log of Spring Modulith and an archive of receipts from the first protocol version) are omitted.

## Entities

| Entity | Purpose | Notes |
|---|---|---|
| `user` | Account with role (`STUDENT`, `STAFF`, `ADMIN`) and status (`INVITED`, `ACTIVE`, `DISABLED`) | Email unique regardless of case. Failed logins and lock time for the account lockout. |
| `resource` | Bookable item or room with hourly price, type (`MOBILE`, `FIXED`) and status (`ACTIVE`, `INACTIVE`) | Deactivating cancels future bookings that can still be changed. |
| `availability` | Weekly opening window of a resource for one role | Day of week, start and end time; one row per window and role. |
| `terminal` | Door terminal assigned to a resource, with its public key | Status `ACTIVE`, `INACTIVE` or `REMOVED`. |
| `booking` | Reservation of a resource by a user | Status, price fixed at booking time (`locked_price`), actual start and end from the receipts. |
| `device` | Registered smartphone with its public key | `key_id` identifies the key in the BLE protocol; revoked devices are kept with `revoked_at`. |
| `receipt` | Signed event from a terminal (`CHECK_IN`, `CHECK_OUT`, `AUTO_END`) | Original message stored as JSON; a conflict reason if it did not match the booking. |
| `invoice` | Invoice for a completed booking or a no-show | Status `DUE`, `PENDING`, `PAID`; the calculation and the PDF are stored with it. |
| `refresh_token`, `one_time_token`, `invitation` | Login sessions, password reset, invitations | Only SHA-256 hashes of the tokens are stored. |
| `audit_log` | Security-relevant events | Actor, action, target, outcome and details as JSON. |

## Booking lifecycle

```mermaid
stateDiagram-v2
    [*] --> BOOKED
    BOOKED --> CANCELLED : cancelled before start − 10 min
    BOOKED --> CHECKED_IN : CHECK_IN receipt
    BOOKED --> NO_SHOW : no check-in until the end
    NO_SHOW --> CHECKED_IN : late CHECK_IN receipt
    CHECKED_IN --> COMPLETED : CHECK_OUT or AUTO_END receipt
    CHECKED_IN --> COMPLETED : no check-out 24 h after the end (MISSING_CHECKOUT)
```

`COMPLETED` stores the end reason (`CHECK_OUT`, `AUTO_END` or `MISSING_CHECKOUT`), which decides how the booking is billed.

## Constraints that protect the business rules

The database enforces the rules that must hold even with concurrent requests:

| Rule | Constraint |
|---|---|
| A resource cannot be booked twice at the same time | Exclusion constraint on `booking`: same resource and overlapping time range are rejected, but only for the blocking statuses `BOOKED` and `CHECKED_IN`. Cancelled bookings free their slot. |
| A booking ends after it starts | `CHECK (end_time > start_time)` |
| Only valid statuses and end reasons | `CHECK` constraints on `booking.status`, `end_reason` and `receipt.type`; an actual end exists exactly when an end reason exists. |
| A terminal event is stored only once | `UNIQUE (terminal_id, event_number)` on `receipt`. A repeated upload is recognized as a duplicate. |
| Receipt fields match their type | Only a `CHECK_IN` has a ticket ID; only an `AUTO_END` has no operation ID. |
| One invoice per booking, unique invoice numbers | `UNIQUE (booking_id)` and `UNIQUE (invoice_number)`; numbers come from a database sequence. |
| One active terminal per resource | Partial unique index on `terminal (resource_id)` for all terminals that are not `REMOVED`. |
| A device key belongs to one device | `UNIQUE (key_id)` on `device` |

Foreign keys to users and bookings use `ON DELETE CASCADE`, except references that must survive a deleted admin (audit log, invitations, invoice status changes), which are set to `NULL`.

## Migrations

| Version | Change |
|---|---|
| V1 | Initial schema |
| V2–V3 | Username, case-insensitive unique email, indexes for login and refresh tokens |
| V4 | Overlap constraint only for blocking statuses; indexes for booking queries |
| V5 | Event publication log for reliable events between modules |
| V6–V7 | Device key IDs and terminal status for the BLE protocol |
| V8 | Receipts of the BLE protocol and booking lifecycle (actual times, end reason, status checks) |
| V9 | Invitations and password reset |
| V10 | Invoice calculation, stored PDF and invoice number sequence |

Migrations are never changed after they are merged; every change is a new version. The integration tests start each run with an empty database and apply all migrations, so a broken migration fails the build.

Because applied migrations stay unchanged, the comments in some of them (`V4`, `V6`, `V7`, `V8`) still cite section and decision numbers of an earlier protocol contract that is no longer in the repository. The current documents are the [BLE protocol](../specs/ble/protocol.md), [recovery and synchronization](../specs/ble/recovery-and-sync.md) and the [REST API](../specs/api/rest-api.md).

Code: [`db/migration`](../../backend/src/main/resources/db/migration)
