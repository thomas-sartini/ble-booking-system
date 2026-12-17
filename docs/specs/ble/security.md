# BLE security

This document explains how the BLE access between the smartphone app and the door terminal is
protected in the implemented system: keys and trust, signatures, the secure channel, the
protections and the known limits.

Message formats and sequences are defined in the [BLE protocol](protocol.md); failure cases and
receipt synchronization in [recovery-and-sync.md](recovery-and-sync.md). The security of the
backend and the web application (passwords, roles, audit log) is described in
[architecture/security.md](../../architecture/security.md).

## Threat model

The terminal has no network connection and decides on its own, using only public keys it already
holds. The smartphone is online during check-in and check-out and carries data between the
backend and the terminal.

The attacker can listen to all BLE traffic and send, drop, delay or change packets, run a
modified app with a registered account and smartphone, and set up a fake terminal. The attacker
cannot extract private keys from the Android Keystore or the iOS Secure Enclave.

The design does not rely on BLE pairing or BLE addresses. Confidentiality, integrity and terminal
authentication come from TLS; the authorization of the user comes from a signature of the
smartphone's device key.

## Keys and trust

All application signatures use ECDSA on the P-256 curve with SHA-256. Random values come only
from a cryptographically secure generator; on the terminal this is the hardware random number
generator of the ESP32 with the radio enabled.

| Key | Created by | Private key stored in | Public key known to |
|---|---|---|---|
| Backend ticket key | Admin, once | Backend secret configuration (`BLE_TICKET_PRIVATE_KEY`, `BLE_TICKET_KID`) | Every terminal, through provisioning |
| Terminal identity key | Terminal, with `keygen` in setup mode | Non-volatile storage of the terminal | Backend (admin registration), app (with each ticket), TLS certificate of the terminal |
| Device key | App, once per installation and user | Android Keystore (StrongBox if available) or iOS Secure Enclave, not exportable | Backend (device registration), terminal (inside each ticket) |
| TLS session keys | TLS library, per connection | Memory only, deleted at disconnect | – |

Trust is established in two places:

- **Terminal provisioning.** In setup mode the terminal creates its identity key and prints the
  public key. The admin registers the terminal in the web admin and receives a provisioning
  bundle with the terminal and resource IDs, the public backend ticket keys and the current
  backend time. The terminal stores the keys and sets its clock from the bundle. Setup mode
  requires a jumper inside the locked box, so only someone with physical access can provision a
  terminal (see the [terminal firmware README](../../../terminal/firmware/booking_terminal/README.md)).
- **Device registration.** After login the app creates its device key and registers the public
  key with the backend. A user can have at most three active devices; registering a fourth
  revokes the oldest one.

The app never learns the terminal key from the terminal itself. It receives the expected key from
the backend over HTTPS, together with the ticket.

## Signed objects

| Object | Signed by | What the signature proves |
|---|---|---|
| Check-in ticket | Backend ticket key | This booking may be checked in at this terminal and resource, by the smartphone with this device key, within this time window. |
| Terminal update | Backend ticket key | The backend has stored all events of this terminal up to the acknowledged number, and the time at which it said so. |
| Proof | Device key | The owner of this smartphone performs this action now. The signature covers the fresh challenge, the operation ID, the action, the booking, the terminal, the resource and the ticket ID. |
| Receipt | Terminal identity key | This event happened at this terminal at this time, with trusted or untrusted time. The backend can check it independently of the smartphone that delivered it. |

A ticket is valid for at most 30 minutes, ends at the latest 10 minutes before the booking ends
and can be used for one check-in only. Tickets are signed but not encrypted; they are only sent
inside TLS.

## Secure channel

The app is the TLS client and the terminal the TLS server. TLS runs over an L2CAP
connection-oriented channel; no application data is sent outside TLS, also not in development
builds.

- **Protocol version.** TLS 1.2 with `TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256` on the P-256
  curve. TLS 1.3 is not used, because the TLS library of the terminal (mbedTLS 2.28) supports
  only TLS 1.2.
- **Terminal authentication.** The terminal presents a self-signed certificate with its identity
  key. The app accepts it only if the key is exactly the one the backend delivered for the booked
  terminal.
- **Restrictions.** Extended Master Secret is required. Renegotiation, session resumption and
  compression are disabled; every connection uses a fresh full handshake.
- **Identification.** After the handshake the terminal reports its terminal and resource IDs.
  The app continues only if they match the booking.
- **Challenge.** Before any action the terminal sends a random 32-byte challenge. It is valid for
  10 seconds, only within the current connection, and is deleted after the first proof attempt.

## Protections

| Threat | Protection |
|---|---|
| Eavesdropping or changing messages | All application messages run inside TLS. |
| Fake terminal | The app pins the terminal key from the backend and checks the terminal and resource IDs. |
| Copied ticket | The ticket is bound to one device key; without the signature of that device the terminal rejects it. |
| Replayed proof | Each proof covers a fresh challenge of the current connection. |
| Reused ticket | The terminal stores the ID of every used ticket until 10 minutes after its expiry and rejects it again. |
| Repeated request after a lost answer | The operation ID makes the request idempotent: the terminal returns the saved receipt without a new event and without moving the latch. |
| Forged or changed receipt | The backend verifies the terminal signature, the format and the resource, and rejects receipts of removed terminals. |
| Forged terminal update | The terminal verifies the backend signature and never accepts an acknowledgement above its own newest event. |
| Clock set back on the terminal | The terminal compares its real-time clock with the last time it has seen. If the clock runs behind or has stopped, it marks the time as untrusted and refuses new check-ins. A trusted clock is never set back by an update. |
| Reading receipts without a booking | Receipts are only handed out after a valid proof. |
| Latch opens but the event is lost | The terminal writes loan state, event, receipt and used ticket in one atomic step and moves the latch only afterwards. |

## Revocation

- **Device.** A user revokes a device on the "My devices" page; an admin can deactivate the whole
  account. Neither then receives new tickets. The terminal is offline and has no deny list, so
  the revocation takes effect at the terminal when the last issued ticket expires: after at most
  1830 seconds (30 minutes plus 30 seconds clock tolerance). A revoked device can still check
  out an active loan.
- **Terminal.** An admin sets a terminal to `INACTIVE` for maintenance: no new tickets, but its
  receipts are still accepted. A lost or compromised terminal is set to `REMOVED`: no tickets,
  and its receipts are rejected. A replacement is registered as a new terminal.
- **Backend ticket key.** For a rotation the admin configures a next key. Provisioning bundles
  then contain both keys, every terminal is provisioned again, and afterwards the next key becomes
  the current one. The terminal identity keys are not affected.

## Terminal security rules

- Setup mode is only entered at boot with the setup jumper (D4 to GND) inside the box.
- `keygen` only works on a terminal that is not provisioned; a provisioned terminal keeps its key.
- A factory reset needs setup mode and an explicit confirmation. It erases all records, so it is
  only done when all receipts are uploaded (`unacked` is 0).
- Keys, tickets, proofs, challenges, signatures and receipt contents are never logged. In normal
  mode the serial output shows only state changes, error codes and, while the link diagnostics
  (`kLinkDiagnostics`) are switched on, connection events.
- The development build with `CHECKIN_FIXTURE_DEV` accepts USB test commands that can open the
  latch. It is only used for tests and never stays on a box that guards anything.

## Known limits

The prototype accepts the following limits; a production system would have to address them.

- **Unencrypted flash.** Flash encryption and secure boot are not enabled, because they change the
  ESP32 eFuses irreversibly. Someone who opens the box can read the terminal identity key and
  forge receipts for its resource; the admin can then set the terminal to `REMOVED`.
- **Relay attacks.** Forwarding a live connection between a victim's smartphone and the terminal
  is not prevented. The proof is also not bound to the TLS channel, because mbedTLS 2.28 does not
  offer the TLS exporter (mode `NO_EXPORTER`). Recorded proofs still fail because of the fresh
  challenge.
- **Receipts of other users.** A smartphone with a valid proof also delivers pending receipts of
  other users to the backend. It can read their identifiers and timestamps, but no names or email
  addresses.
- **Clock recovery.** An untrusted terminal clock cannot be made trusted by a terminal update,
  because an old update could be replayed. Only provisioning restores it, and because the web
  admin shows the bundle only once, the terminal must in practice be reset and registered again.
- **Software-backed keys.** On Android devices without StrongBox the device key is stored in the
  software-backed keystore.
- **Out of scope:** jamming the radio, and access without a booking (walk-in use).

## Implementation

| Part | Code |
|---|---|
| Ticket and update signing | [`TicketSigningService.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket/TicketSigningService.java), [`TerminalUpdateSigningService.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket/TerminalUpdateSigningService.java) |
| Device registration and limit | [`DeviceService.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/device/DeviceService.java) |
| Receipt verification | [`ReceiptUploadService.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket/internal/ReceiptUploadService.java) |
| Android device key | [`AndroidDeviceKeyProvider.kt`](../../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/device/AndroidDeviceKeyProvider.kt) |
| Android TLS pinning | [`PinnedTlsClient.kt`](../../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ble/connection/PinnedTlsClient.kt) |
| iOS device key | [`IosDeviceKeyProvider.swift`](../../../mobile/iosApp/iosApp/Device/IosDeviceKeyProvider.swift) |
| iOS TLS pinning | [`TerminalTls.swift`](../../../mobile/iosApp/iosApp/BLE/Connection/TerminalTls.swift) |
| Terminal TLS server and certificate | [`tls_server.cpp`](../../../terminal/firmware/booking_terminal/src/session/tls_server.cpp), [`tls_certificate.cpp`](../../../terminal/firmware/booking_terminal/src/session/tls_certificate.cpp) |
| Terminal ticket and proof check | [`jws.cpp`](../../../terminal/firmware/booking_terminal/src/protocol/jws.cpp), [`authorization.cpp`](../../../terminal/firmware/booking_terminal/src/protocol/authorization.cpp) |
| Terminal clock | [`clock_policy.cpp`](../../../terminal/firmware/booking_terminal/src/device/clock_policy.cpp) |
| Terminal setup and provisioning | [`usb_setup.cpp`](../../../terminal/firmware/booking_terminal/src/setup/usb_setup.cpp) |
