# BLE security

This document explains how the BLE access between the smartphone app and the door terminal is
protected: which keys exist and who trusts them, what each signature proves, how the secure
channel works, which attacks are prevented and where the prototype stops. It describes the
implemented system.

The message formats, signing strings and sequences are defined in the
[BLE protocol](protocol.md). The security of the backend and the web application (passwords,
roles, audit log) is described in [architecture/security.md](../../architecture/security.md).
Failure cases and receipt synchronization are described in
[recovery-and-sync.md](recovery-and-sync.md).

## Threat model

The terminal has no network connection. It decides on its own, using only public keys it already
holds. The smartphone is online during check-in and check-out and carries data between the
backend and the terminal.

The attacker can:

- listen to all BLE traffic and send, drop, delay or change packets,
- run a modified app, own a registered account and a registered smartphone,
- set up a fake terminal.

The attacker cannot extract private keys from the Android Keystore or the iOS Secure Enclave.

The security goals are:

- A fake terminal receives no sensitive data.
- Nobody in radio range can read or change application messages.
- A copied ticket is useless on another smartphone.
- Recorded traffic cannot be replayed.
- A repeated request never triggers a second action.
- A clock set back on the terminal is detected.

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
  public key. The admin registers the terminal in the web admin with this key and receives a
  provisioning bundle. The bundle contains the terminal and resource IDs, the public backend
  ticket keys and the current backend time. The terminal stores the keys and sets its clock
  from the bundle time. Setup mode requires a jumper inside the locked box, so only someone with
  physical access can provision a terminal. The procedure is described in the
  [terminal firmware README](../../../terminal/firmware/booking_terminal/README.md).
- **Device registration.** After login the app creates its device key and registers the public
  key with the backend. A user can have at most three active devices; registering a fourth
  revokes the oldest one. Users see and revoke their devices on the "My devices" page.

The app never learns the terminal key from the terminal itself. It receives the expected key from
the backend over HTTPS, together with the ticket.

## Signed objects

| Object | Signed by | What the signature proves |
|---|---|---|
| Check-in ticket | Backend ticket key | This booking may be checked in at this terminal and resource, by the smartphone with this device key, within this time window. |
| Terminal update | Backend ticket key | The backend has stored all events of this terminal up to the acknowledged number, and the time at which it said so. |
| Proof | Device key | The owner of this smartphone performs this action now. The signature covers the fresh challenge, the operation ID, the action, the booking, the terminal, the resource and the ticket ID. |
| Receipt | Terminal identity key | This event happened at this terminal at this time, with trusted or untrusted time. The backend can check it later, independently of the smartphone that delivered it. |

A ticket is valid for at most 30 minutes and ends at the latest 10 minutes before the booking
ends. Every ticket has a unique ID and can be used for one check-in only. Tickets are signed but
not encrypted; they are only ever sent inside TLS.

## Secure channel

The app is the TLS client and the terminal the TLS server. TLS runs over an L2CAP connection-oriented
channel; no application data is sent outside TLS, also not in development builds.

- **Protocol version.** Both sides use TLS 1.2 with the cipher suite
  `TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256` on the P-256 curve. TLS 1.3 is not used,
  because the TLS library of the terminal (mbedTLS 2.28) supports only TLS 1.2.
- **Terminal authentication.** The terminal presents a self-signed certificate containing its
  identity key. The app accepts the connection only if this key is exactly the key the backend
  delivered for the booked terminal. Any other key aborts the handshake.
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
  account. A revoked device or a deactivated account receives no new tickets. The terminal is
  offline and has no deny list, so a revocation takes effect at the terminal when the last ticket
  issued to that device expires: after at most 1830 seconds (30 minutes plus 30 seconds clock
  tolerance). A revoked device can still check out an active loan.
- **Terminal.** An admin sets a terminal to `INACTIVE` for maintenance: no new tickets are issued,
  but its receipts are still accepted. A lost or compromised terminal is set to `REMOVED`: no
  tickets, and its receipts are rejected. A replacement is registered as a new terminal.
- **Backend ticket key.** For a rotation the admin configures a next key. Provisioning bundles
  then contain both keys, every terminal is provisioned again, and afterwards the next key becomes
  the current one. The terminal identity keys are not affected.

## Terminal security rules

- Setup mode is only entered at boot with the setup jumper (D4 to GND) inside the box.
- `keygen` only works on a terminal that is not provisioned; a provisioned terminal keeps its key.
- A factory reset is only allowed in setup mode with an explicit confirmation. It erases all
  records, so it is only done after all receipts are uploaded (`unacked` is 0).
- Keys, tickets, proofs, challenges, signatures and receipt contents are never logged. In normal
  mode the serial output shows only state changes, error codes and, while the link diagnostics
  (`kLinkDiagnostics`) are switched on, connection events.
- The development build with `CHECKIN_FIXTURE_DEV` accepts test commands over USB that can open
  the latch. It is only used for tests and never stays on a box that guards anything.

## Known limits

The prototype accepts the following limits. A production system would have to address them.

- **Unencrypted flash.** Flash and storage encryption are not enabled, because enabling them
  changes the ESP32 eFuses irreversibly. Someone who opens the box can read the terminal identity
  key, impersonate the terminal and forge receipts for its resource. The admin can then set the
  terminal to `REMOVED`. Production: flash encryption, storage encryption and secure boot.
- **Relay attacks.** An attacker who forwards a live connection between a victim's smartphone and
  the terminal is not stopped; encryption does not prevent this. In addition, the proof is not
  cryptographically bound to the TLS channel, because mbedTLS 2.28 does not offer the TLS exporter
  (mode `NO_EXPORTER`). Recorded proofs still fail, because the challenge is fresh, but forwarding
  a live proof between two connections is not excluded cryptographically.
- **Receipts of other users.** A smartphone with a valid proof also picks up pending receipts of
  other users and delivers them to the backend. It can read their identifiers and timestamps, but
  no names or email addresses. TLS protects against outsiders, not against the receiving
  smartphone. Production: encrypt the receipts for the backend.
- **Revocation delay.** A revoked device can still check in for up to 1830 seconds (see
  [Revocation](#revocation)).
- **Clock recovery.** Once the terminal clock is untrusted, a signed terminal update cannot make it
  trusted again, because an old update could be replayed. The clock is only restored by
  provisioning. The web admin shows the provisioning bundle only once, at registration, so in
  practice the terminal must be reset and registered again.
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
