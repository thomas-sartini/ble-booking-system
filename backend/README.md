# Backend

REST API of the BLE Booking System (Spring Boot, Spring Modulith, PostgreSQL). Structure and design are described in the
[backend architecture](../docs/architecture/backend.md), the endpoints in the [REST API](../docs/specs/api/rest-api.md).

Run the tests with `./mvnw verify` (needs Docker for Testcontainers); running the system is described in the
[local setup](../docs/local-setup.md).

## Emails

All emails (booking mails, invitations, password reset) go through one `MailService` in the `notification` module. The
provider is chosen with `APP_MAIL_PROVIDER`:

- `smtp` (default): Spring's `JavaMailSender` with `SPRING_MAIL_*`, e.g. Mailpit locally.
- `brevo`: `POST https://api.brevo.com/v3/smtp/email` with the header `api-key: $BREVO_API_KEY`, sender
  `APP_MAIL_FROM` with the name "BLE Booking", plain-text body (`textContent`).

If a mail cannot be sent (provider down, wrong key, no SMTP host), the service logs
`Could not send <KIND> mail via <PROVIDER> (<error type>[, HTTP <status>])` and writes an audit entry `MAIL_FAILED`
(`target_entity = MAIL`, outcome `FAILURE`, details: `kind`, `provider`, `error` type, `httpStatus`). Neither the log nor
the audit entry contains the recipient, the mail text, a token or the API key, and the action that triggered the mail is
**not** rolled back: an invitation stays and a password reset request still answers 202.
Booking mails are retried on restart as described below.

Invitation and password reset mails are sent **asynchronously after the commit** (a transaction synchronization `afterCommit` hands the mail to the application task executor), so the response time does not show whether an address exists and a rolled-back request sends no dead link. The raw token exists only in memory until the mail is sent, and in the mail; there is deliberately no Spring event (Spring Modulith would persist it, token included, in `event_publication`). Consequence: a failed account mail is audited as `MAIL_FAILED` but not retried; the admin invites again, the user requests a new link.

### Configuration

| Variable | Default | Meaning |
|---|---|---|
| `APP_MAIL_ENABLED` | `false` | Send emails at all. If `false`, mails are skipped with a log line (`mail disabled, skipped <KIND> mail`) and count as sent. |
| `APP_MAIL_PROVIDER` | `smtp` | `smtp` or `brevo` |
| `APP_MAIL_FROM` | `no-reply@ble-booking.local` | Sender address (with Brevo it must be a verified sender) |
| `BREVO_API_KEY` | – | Brevo API key, only for `APP_MAIL_PROVIDER=brevo`. Without it every delivery fails with an audit entry. |
| `APP_MAIL_BREVO_URL` | `https://api.brevo.com/v3/smtp/email` | Brevo endpoint (change only for tests) |
| `APP_WEB_BASE_URL` | `http://localhost:5173` | Base URL of the web app. Links in mails are `<APP_WEB_BASE_URL>/register?token=…` and `<APP_WEB_BASE_URL>/reset-password?token=…`. |
| `SPRING_MAIL_HOST` | – | SMTP host (provider `smtp`). If it is empty while mails are enabled, every delivery fails (see below). |
| `SPRING_MAIL_PORT` | `25` | SMTP port |
| `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | – | SMTP login, only for a real SMTP provider |

### Invoices

The invoice and the Swiss QR payment part use a structured creditor address. These defaults apply to local development
and tests; set the values through environment variables in production ([billing](../docs/specs/api/billing.md)):

| Variable | Default | Meaning |
|---|---|---|
| `APP_INVOICE_CREDITOR_NAME` | `Hochschule Luzern - Informatik` | Creditor name in the invoice header and QR payment part |
| `APP_INVOICE_CREDITOR_SITE` | `Campus Zug-Rotkreuz` | Additional site line in the invoice header |
| `APP_INVOICE_CREDITOR_STREET` | `Suurstoffi` | Street in the invoice header and QR payment part |
| `APP_INVOICE_CREDITOR_HOUSE_NO` | `1` | House number |
| `APP_INVOICE_CREDITOR_POSTAL_CODE` | `6343` | Postal code |
| `APP_INVOICE_CREDITOR_TOWN` | `Risch-Rotkreuz` | Town |
| `APP_INVOICE_CREDITOR_COUNTRY` | `CH` | ISO country code |
| `APP_INVOICE_CREDITOR_IBAN` | `CH93 0076 2011 6238 5295 7` | IBAN for the QR payment part |

Locally, `docker compose up -d postgres mailpit` starts [Mailpit](https://mailpit.axllent.org/): SMTP on
`localhost:1025`, web UI on http://localhost:8025. With the values from `.env.example`
(`APP_MAIL_ENABLED=true`, `SPRING_MAIL_HOST=localhost`, `SPRING_MAIL_PORT=1025`) every email shows up there.

On Railway set `APP_MAIL_PROVIDER=brevo`, `BREVO_API_KEY`, `APP_MAIL_FROM` (a sender verified in Brevo),
`APP_WEB_BASE_URL` (the public URL of the web app) and `APP_MAIL_ENABLED=true`. Until then `APP_MAIL_ENABLED` stays
`false`.

The mail server is not part of `/actuator/health` (`management.health.mail.enabled=false`): a mail outage must
not make the API look unhealthy.

## Accounts: invitations, users, password reset

Roles and accounts are managed by admins; nobody registers on their own.

| Endpoint | Who | Result |
|---|---|---|
| `POST /admin/invitations` `{email, role}` | ADMIN | `201` `{id, email, role, createdAt, expiresAt}`; mail with `…/register?token=…`, sent after the commit. `409 USER_EXISTS` if the email is registered. An open invitation for the same address is revoked and replaced. |
| `GET /admin/invitations` | ADMIN | open invitations (not used, revoked or expired), newest first, paged |
| `DELETE /admin/invitations/{id}` | ADMIN | `204`; `404` if it is not open |
| `GET /invitations/{token}` | public | `{email, role}` |
| `POST /invitations/{token}/accept` `{username, firstName, lastName, password}` | public | `201` with the new user (role of the invitation, status ACTIVE). `409 USER_EXISTS` if the username is taken. |
| `GET /admin/users?role&status&q&page&size` | ADMIN | paged users, sorted by name; `q` searches email, username and names; `status` is `ACTIVE` or `DEACTIVATED` |
| `PATCH /admin/users/{id}` `{firstName?, lastName?, role?, status?}` | ADMIN | the user; `status` is `ACTIVE` or `DEACTIVATED` (stored as `DISABLED`). Deactivating revokes all refresh tokens of the user. |
| `POST /auth/password-reset` `{email}` | public | always `202`; if an ACTIVE user has the email, a mail with `…/reset-password?token=…` is sent |
| `POST /auth/password-reset/{token}` `{password}` | public | `204`; sets the password, clears the login lock, revokes all refresh tokens of the user |

- Tokens (invitation, reset) are 32 random bytes, Base64URL. Only the SHA-256 hash is stored (`invitation`,
  `one_time_token` with purpose `PASSWORD_RESET`), the raw token exists only in the mail. They work once; invitations are
  valid for 72 hours, reset links for 1 hour. A new reset request makes older links useless.
- Any invalid, expired, revoked or used invitation token is `410 INVITATION_INVALID`; for a reset token it is
  `410 RESET_TOKEN_INVALID`. Passwords need 10 to 128 characters.
- An admin cannot deactivate or demote themselves (`409 SELF_CHANGE_FORBIDDEN`) and the last active admin stays
  (`409 LAST_ADMIN`). Account changes are serialized with a lock on the active admins, so two admins cannot demote each
  other at the same time.
- Refresh tokens are revoked, but an access token stays valid until it expires (15 minutes), as for every logout.

Audit entries (actor, target `INVITATION` or `USER`): `INVITATION_CREATED`, `INVITATION_REVOKED` (also when an invitation is
replaced), `INVITATION_ACCEPTED` (actor is the new user), `USER_UPDATED` (details: changed fields, old and new role, no
names), `USER_DEACTIVATED`, `PASSWORD_RESET`, and `MAIL_FAILED` (see above). Emails and tokens are never written to the audit log.

## Booking emails

After a booking is created, extended or cancelled, the owner gets a plain-text email (FR-07.01):

- `booking` publishes `BookingConfirmed(bookingId)` / `BookingExtended(bookingId)` / `BookingCancelled(bookingId)` inside the booking transaction.
- `notification` listens with `@ApplicationModuleListener`: asynchronously, **after** the commit, in its own
  transaction. It loads the booking and the owner through the public APIs and sends the email over SMTP.
- Rejected bookings and the repeated cancellation of an already cancelled booking publish no event, so they send
  nothing. An email failure never undoes a booking or a cancellation.

With `APP_MAIL_ENABLED=false` the listener logs `mail disabled, skipped booking <id>` and completes. Settings: see
"Emails" above.

### Failed deliveries and retry (FR-07.02)

The Spring Modulith **event publication registry** records every listener call in the table `event_publication`
(migration `V5`), in the same transaction as the booking:

1. The row is written with `completion_date = NULL` when the booking commits.
2. If the email is sent (or skipped because mail is disabled), the row is marked completed (`completion_date` set,
   `status = 'COMPLETED'`).
3. If sending fails (SMTP or Brevo down, wrong credentials or key, no host), the mail service logs and audits the failure
   (see "Emails"), the listener logs `Could not send <CONFIRMED|EXTENDED|CANCELLED> mail for booking <id>, will be retried on
   restart` and the row stays incomplete (`status = 'FAILED'`). The log never contains the address or the email text.
   Every retry that fails writes another `MAIL_FAILED` audit entry.
4. On the next start of the application, all incomplete rows are re-submitted
   (`spring.modulith.events.republish-outstanding-events-on-restart=true`), so the email is sent once the SMTP
   server works again.

Show the deliveries that have not succeeded (yet):

```sql
SELECT id, event_type, serialized_event, status, completion_attempts, publication_date, last_resubmission_date
FROM event_publication
WHERE completion_date IS NULL
ORDER BY publication_date;
```

`serialized_event` contains only the booking id, e.g. `{"bookingId":42}`. To retry, fix the mail configuration and
restart the backend. Completed rows can be removed at any time:
`DELETE FROM event_publication WHERE completion_date IS NOT NULL;`

Before a confirmation or extension mail is (re-)sent, the listener checks that the booking is still `BOOKED`, so a confirmation
retried after a restart never arrives after the booking was cancelled.

### Delivery guarantee: at-least-once

Every event creates exactly one publication and one email in normal operation; the repeated cancellation creates
none. A **duplicate** email is possible in one case only: the application crashes after the SMTP server accepted the
email and before the publication was marked completed. On restart the publication is still incomplete and the email
is sent again.

This is accepted. A table of sent emails would not close the gap completely, because the crash can also happen
between sending and recording, so no extra migration was added for it.
