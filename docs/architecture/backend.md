# Backend Architecture

The backend is the central authority of the system: it decides who may book, issues the signed tickets for the terminal, evaluates the terminal receipts and creates the invoices. It is a single Spring Boot application with a PostgreSQL database, divided into modules with explicit boundaries.

## Framework and rationale

| Choice | Reason |
|---|---|
| Java 25, Spring Boot 4.1 | The team knows Java; Spring provides security, persistence, validation and scheduling out of the box. |
| Modular monolith (Spring Modulith) | Clear separation of the domains without the operational cost of several services. One deployment, one database, one transaction. |
| PostgreSQL with Flyway | Constraints protect the invariants even under concurrent requests (see below). The schema is versioned in migrations; Hibernate only validates it. |
| REST with JSON | Simple to consume from the web app and the mobile app. |

## Modules

Each module is a top-level package and declares which other modules it may use. All modules use `common` (configuration, security, error handling, BLE cryptography) and `audit`, which are omitted in the diagram.

```mermaid
flowchart LR
    auth --> user
    auth --> notification
    device --> user
    booking --> resource
    booking --> user
    booking --> device
    ticket --> booking
    ticket --> device
    ticket --> resource
    ticket --> user
    invoice --> booking
    invoice --> resource
    invoice --> user
    invoice --> notification
    notification --> booking
    notification --> resource
    notification --> user
```

| Module | Responsibility |
|---|---|
| `user` | Users, role (STUDENT, STAFF, ADMIN) and status |
| `auth` | Login, tokens, invitations, password reset |
| `resource` | Resources, opening windows, prices and the terminals assigned to them |
| `device` | Registered smartphones and their public keys |
| `booking` | Bookings, availability, walk-in, terminal receipts and the resulting status changes |
| `ticket` | Signed tickets for the check-in, signed terminal updates, receipt upload |
| `invoice` | Price calculation, PDF invoice with Swiss QR bill |
| `notification` | Email delivery (SMTP or Brevo HTTP API) and booking emails |
| `audit` | Log of security-relevant events, readable by admins |

The module boundaries are verified on every build by an automated test ([`ModularityIT`](../../backend/src/test/java/ch/hslu/blebooking/backend/ModularityIT.java)): a module may only use the public types of the modules it declares, and cycles fail the build.

### Inside a module

Every module has the same structure:

- **Public package:** REST controllers, the service interface other modules may call, DTOs and events.
- **`internal` package:** service implementations, JPA entities and repositories. Other modules cannot access it.

Three layer rules are checked automatically ([`ArchitectureIT`](../../backend/src/test/java/ch/hslu/blebooking/backend/ArchitectureIT.java)): controllers do not use repositories, controllers never return entities, and repositories are only used by services. Entities therefore never leave a module; the API returns DTOs only.

### Communication between modules

- **Synchronous calls** through the public interface, when the result is needed immediately (for example, booking checks that the resource is active).
- **Events after the commit** for follow-up work that must not block or roll back the main operation. A finished booking publishes `BookingFinished`, which creates the invoice; confirmations and cancellations send emails. The events are stored in the database together with the transaction and are delivered again after a restart, so no invoice or email is lost.

## Consistency and concurrency

Several clients can change the same booking at the same time: users in the web app, the app uploading receipts and the background job. The backend relies on the database rather than on prior checks in Java:

| Risk | Protection |
|---|---|
| Two overlapping bookings for the same resource | Exclusion constraint in PostgreSQL. The losing request gets `BOOKING_OVERLAP`, also when a booking is extended. |
| Receipt, cancellation and expiry job change the same booking | The booking row is locked (`SELECT … FOR UPDATE`) and its status is read again under the lock. |
| A booking is created while its resource is deactivated | The resource row is locked in shared mode until the booking is committed. |
| The same booking is invoiced twice | Transaction-scoped advisory lock per booking and a unique invoice per booking. |

All time-dependent rules use an injected clock, so tests can set the time exactly. Business dates (slots, invoices) are evaluated in `Europe/Zurich`.

### Background job

Every 5 minutes, a job closes bookings that did not run to the end: `BOOKED` after the end becomes `NO_SHOW`, and `CHECKED_IN` more than 24 hours after the end becomes `COMPLETED` with the end reason `MISSING_CHECKOUT`. Each booking is processed in its own transaction with the same row lock, so a receipt arriving at the same moment is handled correctly.

## Authentication and authorization

- **Login** with email or username and password (Argon2 hash). After 5 failed attempts the account is locked for 15 minutes.
- **Access token:** JWT signed with HS256, valid 15 minutes, contains user ID and role. The API is stateless.
- **Refresh token:** random value, valid 7 days, stored only as a SHA-256 hash. Each use issues a new one; reusing an old token revokes all tokens of the user.
- **Roles:** all endpoints except login, invitation and health require a token. Admin endpoints (`/admin/**`) are restricted to ADMIN with method security.
- **Ownership** is checked in the services: a user who requests someone else's booking gets `404`, so the existence of foreign data is not revealed.

Ticket signing keys, device keys and the threat model are described in the [security concept](security.md).

## Error handling

All errors use the standard format *Problem Details* (RFC 9457) with an additional machine-readable `code`:

```json
{ "status": 409, "detail": "A booking can only be changed until 10 minutes before its start.", "code": "CHANGE_WINDOW_CLOSED" }
```

Services throw an `ApiException` with one of 24 error codes, each mapped to an HTTP status. A central handler converts it into the response. Unexpected exceptions are logged and answered with a generic `500` without internal details. The clients decide on the `code`, not on the text.

## Testing

| Level | What | Tools |
|---|---|---|
| Integration tests (44) | REST endpoints through HTTP, against a real PostgreSQL, including migrations, emails and invoices | Spring Boot Test, Testcontainers |
| Unit tests (13) | Price calculation, signatures and BLE test vectors, receipt format, email content, rate limiting | JUnit 5 |
| Concurrency tests | Parallel bookings, extensions, cancellations and receipts | Threads against the real database |
| Architecture tests | Module boundaries and layer rules | Spring Modulith, ArchUnit |

The tests run with a controllable clock, so time limits such as the check-in window or the change deadline are tested to the second. The GitHub pipeline runs the complete test suite (`./mvnw verify`) for every pull request and measures the coverage with JaCoCo.

Code: [`backend`](../../backend) · API: [REST API](../specs/api/rest-api.md) · Deployment: [deployment.md](deployment.md)
