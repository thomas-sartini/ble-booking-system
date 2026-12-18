# Security Architecture

This document describes how the system protects accounts, data and physical access. The cryptographic details of the BLE protocol (keys, tickets, receipts, replay protection) are specified in [BLE security](../specs/ble/security.md); this document gives the overall picture and covers the web and backend side.

## Assets and threat model

| Asset | Why it matters |
|---|---|
| Physical access to the compartment | Theft or unbilled use of equipment |
| User accounts and admin rights | Bookings, invoices and administration in someone else's name |
| Booking, receipt and invoice data | Billing must be correct and traceable |
| Signing keys (backend, terminal, device) | Whoever holds a private key can issue tickets, receipts or proofs |
| Personal data (name, email, usage history) | Protected under data protection law |

**Attacker.** We assume an attacker who can listen to and manipulate all BLE radio traffic, run a modified app, own a valid account and a registered device, set up a fake terminal and send arbitrary requests to the public API. He cannot extract non-exportable keys from the phone's secure hardware (Android Keystore, iOS Secure Enclave).

**Out of scope** for the prototype: relay attacks between a victim's phone and the terminal, physical attacks on the terminal hardware, radio jamming and denial-of-service attacks on the hosting platform.

## Trust model

```mermaid
flowchart LR
    backend["Backend<br/>ticket signing key"]
    app["Mobile app<br/>device key (non-exportable)"]
    terminal["Terminal<br/>identity key"]

    backend -- "signed ticket (via app)" --> terminal
    terminal -- "signed receipt (via app)" --> backend
    app -- "proof signed with device key" --> terminal
```

Each component signs what it is responsible for, and each receiver checks the signature with a public key it already knows. The phone only **carries** tickets and receipts; it cannot change them without breaking the signature. The terminal therefore trusts the backend without a network connection, and the backend trusts the terminal's receipts without talking to it.

| Key | Owner | Stored in | Used for |
|---|---|---|---|
| Ticket key (P-256) | Backend | Secret environment variable on the hosting platform | Signing check-in tickets and terminal updates |
| Terminal identity key (P-256) | Terminal, generated on the device | Terminal flash | TLS server identity, signing receipts |
| Device key (P-256) | Mobile app, one per installation and user | Android Keystore / iOS Secure Enclave, not exportable | Proving the phone's identity at the terminal |

The backend ticket key can be rotated: a second key is configured and distributed to the terminals before the switch. A user can have at most 3 active devices; revoking a device stops new tickets immediately, and an already issued ticket expires after at most 30 minutes.

## Account and session security

| Measure | Implementation |
|---|---|
| No self-registration | Accounts are created by invitation from an admin; the invitation link is valid 72 hours and can be used once. |
| Password storage | Argon2 hash; minimum length 10 characters. |
| Brute-force protection | After 5 failed logins the account is locked for 15 minutes. Login errors do not reveal whether the account exists. |
| Access token | JWT (HS256), valid 15 minutes, contains only user ID and role. The secret must be at least 32 bytes. |
| Refresh token | Random 32-byte value, valid 7 days, stored only as SHA-256 hash. Rotated on every use; reusing an old token revokes all sessions of the user. |
| Password reset | One-time link valid 1 hour. The request always answers the same, so it cannot be used to test which emails are registered. |
| Deactivated or demoted accounts | Every request checks that the account still exists and is active and takes the role from the database, not from the access token. A deactivated account loses all access at once (`403 FORBIDDEN`, "Your account is not active."), a demoted admin loses the admin endpoints at once, although the access token is valid for up to 15 minutes. |

## Authorization

- **Roles:** `STUDENT`, `STAFF` and `ADMIN`. A resource's opening windows define which roles may book it at which times.
- **Endpoints:** all endpoints except login, invitation acceptance, password reset and the health check require a valid token. Admin endpoints are restricted to `ADMIN` in the backend (method security).
- **Ownership:** users only see and change their own bookings, invoices and devices. A foreign resource is answered with `404`, so its existence is not revealed.
- **The clients decide nothing.** The web app and the mobile app hide actions that are not allowed, but the backend checks every request; the terminal checks every ticket and proof itself.

## Transport security

| Path | Protection |
|---|---|
| Web app and mobile app → backend | HTTPS, terminated by the hosting platform. CORS only allows the configured web origin. |
| Web app delivery | nginx with security headers (`X-Content-Type-Options`, `X-Frame-Options: DENY`, `Referrer-Policy`). |
| Mobile app ↔ terminal | TLS over a BLE L2CAP channel. The app pins the terminal's public key received from the backend, so a fake terminal cannot complete the handshake. No reliance on BLE pairing. |
| Terminal ↔ backend | No direct connection. Receipts and updates are signed end to end and carried by the app. |

## Audit log

Security-relevant events are written to the audit log with actor, target, outcome and details, and can be read by admins in the web app. Logged events include: invitations, account changes and deactivation, device registration and revocation, ticket issued or denied, receipts accepted, rejected or in conflict, conflict resolution, terminal and resource changes, booking extension and admin cancellation, invoice creation and status changes, and failed emails. Tokens, passwords and keys are never written to the audit log or the application logs.

**Open point:** logins, logouts and failed login attempts are not yet recorded in the audit log (requirement FR-07.03); the lockout counter is stored on the user.

## Data protection

- **Data minimization:** the system stores name, email, role, bookings, receipts and invoices; no payment data. Invoices use a sample IBAN in the prototype.
- **Receipts** contain identifiers and times but no names or emails.
- **Accepted prototype limitation:** during synchronization, a phone with a valid proof may carry pending receipts of other users to the backend. They contain no names, but they can be linked to a person. The app does not display or log them. A production system should encrypt these receipts for the backend.
- **Tokens in the browser** are kept in local storage. This is simple, but a successful cross-site scripting attack could read them; React's output escaping and the absence of third-party scripts reduce this risk.

## Known limits of the prototype

| Limit | Consequence | Production measure |
|---|---|---|
| Terminal flash is not encrypted | Physical access reveals the terminal key | ESP32 flash encryption and secure boot |
| No relay protection | An attacker close to both phone and terminal could forward a session | Distance bounding or UWB |
| Login events not audited | Brute-force attempts are only visible through the lockout | Add the audit events |
| One backend instance | In-memory rate limit for receipt uploads | Shared rate limiting |

Related: [Backend architecture](backend.md) · [BLE security](../specs/ble/security.md) · [Deployment](deployment.md)
