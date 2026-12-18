# REST API

The backend offers one REST API for the web app and the mobile app. This document describes the conventions, authentication, endpoints and error contract. Field-level details are in the request and response classes in the backend code; the BLE-specific objects (tickets, receipts, terminal updates) are defined in the [BLE protocol](../ble/protocol.md).

## Conventions

| Topic | Rule |
|---|---|
| Base URL | Hosted: `https://ble-booking-backend.up.railway.app`; local: `http://localhost:8080` |
| Format | JSON in UTF-8; invoice PDFs as `application/pdf` |
| Times | ISO 8601 with offset, for example `2027-03-01T14:00:00+01:00`. Responses use the time zone `Europe/Zurich`. |
| IDs | Numeric IDs; receipts and ticket IDs are UUIDs |
| Money | Decimal string with two places (`"12.50"`) and the currency `CHF` |
| Paging | Admin lists accept `page` (from 0) and `size` (1–100) and answer `{ "items": […], "total", "page", "size" }` |
| Methods | `GET` reads, `POST` creates or triggers an action, `PUT` replaces, `PATCH` changes part of a resource, `DELETE` removes or cancels |

## Authentication

1. `POST /auth/login` with `{ "identifier": "<email or username>", "password": "…" }` returns an access token (15 min), a refresh token (7 days) and the user.
2. Every further request sends `Authorization: Bearer <access token>`.
3. When the access token has expired (`401`), `POST /auth/refresh` with the refresh token returns a new pair. The old refresh token becomes invalid.
4. `POST /auth/logout` revokes the refresh token.

Without a token, only login, refresh, password reset, invitation acceptance and the health check are reachable. Endpoints under `/admin` require the role `ADMIN` and answer `403` otherwise.

## Endpoints

### Account

| Method and path | Purpose |
|---|---|
| `POST /auth/login`, `/auth/refresh`, `/auth/logout` | Session handling (see above) |
| `POST /auth/password-reset` | Request a reset email; always `202`, whether the email exists or not |
| `POST /auth/password-reset/{token}` | Set a new password with the link from the email |
| `GET /invitations/{token}` | Check an invitation link and show its email and role |
| `POST /invitations/{token}/accept` | Create the account with username and password |
| `GET /users/me` | Own profile |

### Resources and bookings

| Method and path | Purpose |
|---|---|
| `GET /resources` | Resources the user's role may book; filters `q`, `type` |
| `GET /resources/{id}` | Details with opening windows and price |
| `GET /resources/{id}/availability?from=&to=` | Free and occupied slots per day (at most 14 days) |
| `POST /bookings` | Book `{ resourceId, start, end }`; checks role, window, slot grid, duration, horizon and overlaps |
| `GET /bookings?scope=upcoming\|past` | Own bookings |
| `GET /bookings/{id}` | One own booking |
| `PATCH /bookings/{id}` | Extend: `{ end }` later than before, until 10 min before the start |
| `DELETE /bookings/{id}` | Cancel, until 10 min before the start |
| `GET /resources/{id}/walk-in`, `POST /resources/{id}/walk-in` | Options for an immediate booking and creating it |

A booking in a response:

```json
{
  "id": 42,
  "resource": { "id": 3, "name": "Game Boy", "type": "MOBILE", "position": "Room D1.12" },
  "start": "2027-03-01T14:00:00+01:00",
  "end": "2027-03-01T15:00:00+01:00",
  "status": "BOOKED",
  "price": "5.00",
  "currency": "CHF",
  "cancellable": true,
  "actualStart": null,
  "actualEnd": null,
  "endReason": null
}
```

`cancellable` tells the client whether the booking can still be changed (extended or cancelled). The backend checks it again on every request.

### Devices, tickets and receipts (mobile app)

| Method and path | Purpose |
|---|---|
| `POST /devices` | Register the phone's public key; a fourth active device revokes the oldest one |
| `GET /devices`, `DELETE /devices/{id}` | List and revoke own devices |
| `POST /bookings/{id}/tickets` | Signed check-in ticket for this booking and device, from 10 min before the start until 10 min before the end. Returns the ticket, its expiry, the terminal (ID and public key) and a signed terminal update. |
| `POST /terminal-receipts` | Upload 1–20 signed terminal receipts. Returns a result per receipt (stored, duplicate, conflict, rejected) and signed terminal updates that acknowledge them. Limited to 30 uploads per minute and user. |

### Invoices

| Method and path | Purpose |
|---|---|
| `GET /invoices`, `GET /invoices/{id}` | Own invoices with positions |
| `GET /invoices/{id}/pdf` | Invoice PDF with Swiss QR bill |

### Administration (role `ADMIN`)

| Method and path | Purpose |
|---|---|
| `GET, POST /admin/resources`, `GET, PUT /admin/resources/{id}` | Manage resources with opening windows and prices |
| `PATCH /admin/resources/{id}/status` | Activate or deactivate; deactivation cancels future bookings that can still be changed |
| `GET, POST /admin/terminals`, `PATCH /admin/terminals/{id}` | Register a terminal (returns the provisioning bundle), change its status |
| `GET /admin/bookings`, `POST /admin/bookings/{id}/cancel` | All bookings with filters, cancel any booking |
| `GET /admin/receipt-conflicts`, `POST /admin/receipt-conflicts/{id}/resolve` | Open receipt conflicts and their resolution |
| `GET, POST /admin/invitations`, `DELETE /admin/invitations/{id}` | Invite users, revoke invitations |
| `POST /admin/invitations/bulk` | Invite up to 200 addresses at once, see [Bulk invitations](#bulk-invitations) |
| `GET /admin/users`, `PATCH /admin/users/{id}` | List users, change role or status |
| `GET /admin/invoices`, `PATCH /admin/invoices/{id}` | All invoices, change the payment status |
| `GET /admin/audit-log` | Audit log with filters |

### Bulk invitations

`POST /admin/invitations/bulk` invites many people in one request, for example a class from a CSV file. The web app reads the CSV file in the browser (columns `email` and optionally `role`, separator `,`, `;` or tab), shows a preview and sends the rows that are ready:

```json
{ "invitations": [ { "email": "anna@example.com", "role": "STUDENT" }, { "email": "ben@example.com", "role": "staff" } ] }
```

- 1 to 200 rows, otherwise `400 VALIDATION_ERROR` and nobody is invited. The role may be written in any case.
- Every row is checked and invited on its own, with the rules of a single invitation: a mail with a link that works once and is valid for 72 hours, and an earlier open invitation for the same address is replaced. One bad row does not stop the others.
- The answer is `200`, also if rows failed. It has `created`, `failed` and one entry per row, in the order of the request, with `position` (starting at 1), the normalised `email`, `role`, `status` and a `message` for a failed row.

| `status` | Meaning |
|---|---|
| `CREATED` | The invitation exists and the mail is on its way |
| `USER_EXISTS` | The address is already registered |
| `DUPLICATE` | The address is in an earlier row of the request; the first one counts |
| `INVALID` | The address is not valid or the role is not `STUDENT`, `STAFF` or `ADMIN` |

The audit log has an `INVITATION_CREATED` entry per invitation and one `INVITATIONS_BULK_CREATED` entry with the counts, without addresses.

## Error contract

Every error is a *Problem Details* object (RFC 9457) with an additional `code`:

```json
{ "status": 409, "detail": "The resource is already booked at this time.", "code": "BOOKING_OVERLAP" }
```

Clients decide on `code`; `detail` is a human-readable explanation and may change.

| HTTP | Codes |
|---|---|
| 400 | `VALIDATION_ERROR`, `INVALID_RECEIPT` |
| 401 | `UNAUTHORIZED`, `AUTHENTICATION_FAILED`, `INVALID_REFRESH_TOKEN` |
| 403 | `FORBIDDEN` |
| 404 | `NOT_FOUND`, also for data of other users |
| 409 | Bookings: `BOOKING_OVERLAP`, `OUTSIDE_AVAILABILITY`, `INVALID_STATUS`, `CHANGE_WINDOW_CLOSED`. Tickets: `BOOKING_NOT_ACTIVE`, `OUTSIDE_CHECKIN_WINDOW`, `NO_TERMINAL`, `DEVICE_REVOKED`. Administration: `DEVICE_EXISTS`, `TERMINAL_EXISTS`, `USER_EXISTS`, `SELF_CHANGE_FORBIDDEN`, `LAST_ADMIN` |
| 410 | `INVITATION_INVALID`, `RESET_TOKEN_INVALID` (expired or already used) |
| 429 | `TOO_MANY_REQUESTS` |
| 500 | `INTERNAL_ERROR`, without internal details |

Related: [Backend architecture](../../architecture/backend.md) · [Billing](billing.md)
