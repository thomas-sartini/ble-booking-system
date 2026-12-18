# BLE Access Protocol – Contract v4

Status: **Version 0.10 — draft for team review (13.12.2026)** · Transport revision of Contract v1, version 0.5 (02.12.2026) · Owner: Nicola · Implements T-003 (BLE Access and Security Concept)

This document is the **binding interface**, once approved, between **Terminal**, **Mobile App**, **Backend** and **Web** for device registration, check-in, check-out, receipts, terminal synchronization and terminal administration. Every component is built in parallel against this contract and the shared test vectors (§17). If something does not fit, change the contract first, then the code.

**Historical revision 0.6 (superseded):** only the terminal is offline; the smartphone is required to be online. BLE data transport changes to L2CAP CoC; TLS 1.3 replaces the proprietary channel handshake and message encryption. Device identity, signed tickets, challenge-response, signed receipts, check-out without a ticket, and the existing REST and receipt formats remain. That historical draft introduced BLE v2; the current contract uses BLE v4, not v2. The receipt format remains v1 (§16). D-S13 and D-S16 record the new direction. The transport details below are a concrete proposal; interoperability and SDK support must be validated before implementation acceptance. Ticket lifetime is unchanged pending a separate decision.

**Historical revision 0.8 (D-S18):** supersedes the 0.7 draft (BLE v3). Retain separate signed UPDATE and proof-gated SYNC, but remove the independent sync grant, JWE envelopes, extra backend endpoints and recipient key. A valid booking/device proof permits synchronization even when the action is rejected with STORAGE_FULL. The prototype explicitly accepts limited disclosure of other users' pending signed receipts to an authenticated courier (§1, §9.2). BLE protocol v4 is incompatible with prior drafts; the signed receipt schema remains v1 and existing backend REST contracts remain unchanged. The TLS requirements of that draft are revised below by D-S19.

**Revision 0.10 (D-S7 revised, D-S20; current, T-119):** an overdue loan now ends **by time**: when the trusted terminal time passes booking end + 15 min, the terminal creates the `AUTO_END` itself, without waiting for another check-in. With the door open it warns periodically and ends the loan as soon as the door is stably closed. New check-ins are refused while an unresolved loan or door-open warning exists. The wire format, receipt schema v1, signed acknowledgement, REST endpoints and the Mobile-online scope are unchanged (§10.3, §10.4, §10.7, §13.3).

**Historical revision 0.9 (D-S19):** TLS 1.3 remains preferred; a restricted TLS 1.2 compatibility profile is permitted. RFC 9266 channel binding is recommended but may be disabled explicitly for the prototype if exporter support is unavailable. TLS, terminal key pinning and fresh device proof remain mandatory. The BLE wire version remains v4 for this unreleased draft; the receipt format remains v1. The selected profile must be validated on the actual platforms (§17.1). No JWE, sync grant, additional backend endpoint or provisioning key is reintroduced.

Keywords: **MUST** = required, **SHOULD** = recommended, **MAY** = optional.
All decisions are listed in §19.

Covers: FR-04.04, FR-05.01–FR-05.06, FR-06.01 (inputs), NFR-01.03, NFR-01.04, NFR-01.05, ER-10–ER-13.

---

## Contents

1. Scope, goals and threat model
2. Responsibilities
3. Identifiers, encodings and limits
4. Crypto suite and signing strings
5. Keys and their lifecycle
6. Backend-signed objects (ticket, terminal update)
7. BLE transport (discovery, L2CAP CoC, JSON text sequences)
8. Secure channel (TLS 1.3 / TLS 1.2 compatibility)
9. Messages after the TLS handshake
10. Terminal behaviour (state machine, processing, storage, clock, hardware)
11. App behaviour (flows, storage, sync, UX)
12. Backend REST API
13. Backend processing and booking lifecycle
14. Web pages
15. Administration procedures
16. Versioning
17. Shared test vectors and reference tool
18. Implementation map (what each team builds)
19. Decision log

---

## 1. Scope, goals and threat model

| Goal | Mechanism | Section |
|---|---|---|
| Terminal works fully offline | Terminal verifies everything with public keys it already has; it never talks to the backend directly | §6, §10 |
| Smartphone is online | Backend HTTPS is available during normal check-in, check-out and synchronization; the terminal remains offline | §11 |
| Fake terminals get no sensitive data | App authenticates the terminal using authenticated TLS with its backend-provided public key pinned, then checks the terminal and resource IDs | §8 |
| Nobody in radio range can read or change application messages | TLS 1.3 preferred or restricted TLS 1.2 over L2CAP CoC | §7, §8 |
| A copied ticket is useless | Ticket bound to one device public key; device signs a fresh challenge | §6.1, §9.4 |
| Recorded traffic cannot be replayed | Authenticated TLS with no early data or resumption, fresh single-use challenge scoped to the current connection, single-use ticket ID; exporter binding when enabled | §8, §9 |
| Retries never cause a second action | Operation ID (`op`); same `op` returns the same receipt | §10.3 |
| Events have exactly-once backend effects | Durable signed receipts, proof-gated courier synchronization, idempotent backend ingestion and signed acknowledgement; eventual delivery requires a successful courier | §9.2, §13.1 |
| Receipt access is restricted at the terminal | No receipt retrieval before valid device proof; authenticated couriers may read pending receipts of other users (accepted prototype privacy limit) | §9.2 |
| Clock rollback is detected and new check-ins fail closed | DS3231 + persisted last seen time + signed updates; clock recovery limits in §10.6 | §10.6 |
| A forgotten check-out does not block the locker forever | Overdue loans end automatically by trusted terminal time (end + 15 min) once the door is closed; an open door triggers a periodic warning | §10.4 |

**Attacker model.** An attacker ("Max") can listen to all BLE traffic, send, drop, delay and change BLE packets, run his own app, own a registered account and device, and set up a fake terminal. He cannot extract keys from Android Keystore / Secure Enclave, or from a production terminal with flash encryption. In the prototype the terminal flash is not encrypted (§10.8, D-S15). Android Keystore hardware backing depends on the actual device; the prototype supports software-backed Keystore when secure hardware is unavailable.

**Out of scope (known limits).** Relay attacks (live forwarding between a victim's phone and the terminal, also not prevented by encryption), physical attacks on the terminal hardware (in the prototype the flash is not encrypted, so someone with physical access can read the terminal identity key, §10.8, D-S15), radio jamming, walk-in access without booking (FR-03.05, separate concept).

**Accepted prototype privacy limitation (D-S18; FR-04.05 / NFR-01.05).** A device with a valid proof in the current TLS session may retrieve the terminal's pending receipts, including those of other users. For example, if Mario disconnects before his check-in receipt is acknowledged, Luca can later authenticate with his own valid booking and receive Mario's receipt as a courier. The receipt contains booking, resource, terminal, device-key, operation and ticket identifiers, event number/type, timestamp/time quality and signature (§9.6), but no names, email addresses, passwords, private keys or complete tickets. These identifiers and times can still be correlated with a person or their activity; they are not anonymous. TLS protects against outsiders, not the receiving phone. Signatures protect authenticity and integrity, not confidentiality. A modified authorized app may inspect or retain another user's receipt. The normal UI MUST NOT display foreign receipts, and applications MUST NOT log receipt contents or use them for anything except delivery; this does not prevent a modified app from reading them. Only pending receipts are retrievable by SYNC, not the historical op log. The backend must keep existing owner/role restrictions on booking and receipt data. This is an explicitly accepted limitation for the prototype, not a claim of full satisfaction of the privacy requirements; production SHOULD encrypt courier payloads for the backend using a vetted implementation or adopt an equivalent privacy-preserving delivery mechanism. No JWE is required in this revision.

**Accepted prototype channel-binding limitation (D-S19).** If the explicitly configured compatibility mode omits the TLS exporter, proofs remain bound to the outstanding fresh challenge and operation in terminal session state, but no longer cryptographically cover the TLS channel itself. Recorded old proofs still fail against fresh challenges; resistance to forwarding a live proof between separate TLS sessions is reduced. This is not distance bounding, even with the exporter. Prefer exporter binding wherever supported; validate the selected mode before deployment (§8.3, §17.1).

**No BLE pairing/bonding.** TLS provides channel confidentiality, integrity and terminal authentication independently of BLE link encryption. Application-level device proof authorizes the caller. Do not rely on BLE addresses or Just Works pairing for authentication.

**Connectivity assumption (D-S13).** The terminal has no Internet connection. The smartphone has Internet connectivity as an operating requirement. A temporary network or server failure is treated as an error/recovery condition, not as a supported offline mobile workflow. The terminal MUST still persist events and verify authorization locally; it cannot assume that a peer is honest or online.

**Offline limits (NFR-01.04).** The longest offline credential is a check-in ticket: at most **1800 s** (+30 s clock skew). Blocking a device therefore takes effect for new check-ins at the terminal after at most **1830 s** under the existing trusted-clock assumptions. A blocked device can still check out while its loan is active (§19 D-S6). The 30-minute lifetime is retained from D-S2 until a shorter value is agreed; on-demand issuance alone does not revoke already issued tickets.

---

## 2. Responsibilities

| | Terminal (ESP32-S3) | Mobile App | Backend | Web |
|---|---|---|---|---|
| Keys | Own identity key (generated on device), TLS certificate with that public key. Backend ticket public key(s). | Device key in Keystore / Secure Enclave. Trusted terminal public keys from backend. | Ticket signing key(s). Terminal and device public keys. | none |
| Decides | Local access: ticket, proof, loan state, door, time | nothing security-relevant | Who gets a ticket; what a receipt means for booking and billing | nothing |
| Stores | Loan, event log + receipts, op log, used ticket IDs, trusted time | Pending operations, receipt outbox, terminal updates, terminal cache | Devices, terminals, receipts, bookings, audit log | nothing |
| Talks to | App (BLE L2CAP CoC + TLS), USB serial for provisioning | Backend (HTTPS), terminal (BLE L2CAP CoC + TLS) | App, Web (HTTPS) | Backend (HTTPS) |

The app is a **courier**: authorization objects and event records it carries between backend and terminal are signed by the sender. A modified app cannot forge their signatures without the corresponding private keys.

---

## 3. Identifiers, encodings and limits

### 3.1 Identifiers

| Name | Type | Source | Example |
|---|---|---|---|
| `bid` booking ID | integer (int64) | backend | `1234` |
| `rid` resource ID | integer (int64) | backend | `3` |
| `tid` terminal ID | integer (int64) | backend at registration | `7` |
| `deviceId` | integer (int64) | backend at registration | `12` |
| `dkid` device key ID | string, 22 chars | `b64u(SHA-256(devicePublicKey65)[0..16])` | `Qm9iX3Rlc3Rfa2V5XzEyMw` |
| `jti` ticket ID | UUID v4, lowercase, 36 chars | backend | `9b1e6c2a-…` |
| `op` operation ID | UUID v4, lowercase, 36 chars | app, before sending | `5f0c3d1e-…` |
| `en` event number | integer ≥ 1 | terminal, +1 per event | `42` |
| `kid` backend key ID | string `[a-z0-9-]{1,32}` | admin | `tk-2026-11` |

### 3.2 Encodings (everyone, everywhere)

| Thing | Encoding |
|---|---|
| Binary in JSON | base64url **without padding** (`b64u`). Decoders MUST reject padding, `+`, `/`, whitespace, a length with `length mod 4 = 1`, and non-canonical encodings (unused trailing bits not zero, e.g. `QR` instead of `QQ`), so every byte array has exactly one accepted string. |
| Application public key | SEC1 uncompressed, 65 bytes `0x04‖X‖Y`, as `b64u` (87 chars). TLS certificate public keys use standard X.509 SubjectPublicKeyInfo (§8.2). |
| Application signature (outside JWS) | raw `r‖s`, 64 bytes, as `b64u` (86 chars). Platform DER output MUST be converted. TLS uses its own standard encodings. |
| Times | Unix epoch **seconds**, UTC, integer |
| JSON | UTF-8, no BOM. Receivers MUST ignore unknown fields and MUST reject missing required fields or wrong types (`BAD_MESSAGE` / `400`). BLE JSON delimitation follows §7.3. |

### 3.3 Validation rules (all receivers)

- Public keys MUST be validated as points on P-256 (mbedTLS `mbedtls_ecp_check_pubkey`; Java/Kotlin: check with `ECPoint` against the curve before use). Invalid → reject.
- Application signatures: `r` and `s` MUST be in `[1, n−1]`. Both high-S and low-S are accepted.
- JWS: exactly 3 parts; the header MUST contain exactly the three members `alg`, `kid`, `typ` and no others; `alg` MUST be `"ES256"` (anything else, including `none`, → reject), `typ` the expected one and `kid` a known key.

### 3.4 Limits

| Limit | Value |
|---|---|
| BLE application message | 2048 bytes of UTF-8 JSON (excluding RFC 7464 delimiters and TLS overhead) |
| Ticket JWS | ≤ 1024 chars |
| Terminal update JWS | ≤ 512 chars |
| Receipts per `SYNC_RESULT` | ≤ 3, and the whole JSON message MUST fit the message limit |
| Receipts per upload request | 1–20 |
| Terminal receipt queue | 200 events hard limit; new CHECK_IN refused at ≥ 190 after valid proof; CHECK_OUT may use the reserved capacity up to 200 |
| Terminal op log | all unacknowledged operations + the last 200 |
| Used ticket store | until `exp` + 10 min, at least 64 entries |
| Active devices per user | 3 |

---

## 4. Crypto suite and signing strings

| Purpose | Algorithm / standard |
|---|---|
| Application signatures | ECDSA P-256 with SHA-256 |
| Secure channel | TLS 1.3 preferred ([RFC 8446](https://www.rfc-editor.org/rfc/rfc8446)); restricted TLS 1.2 compatibility profile (§8.1, [RFC 9325](https://www.rfc-editor.org/rfc/rfc9325)) |
| TLS channel binding | `tls-exporter` ([RFC 9266](https://www.rfc-editor.org/rfc/rfc9266)) recommended; explicitly configured omission permitted for prototype (§8.3) |
| Hash | SHA-256 |
| Random | CSPRNG only (`SecureRandom`, `SecRandomCopyBytes`, `esp_fill_random` with radio enabled) |

TLS implements ephemeral key agreement, key derivation, authenticated encryption, record formatting, nonces and sequence numbers internally. The application MUST NOT implement them again or export traffic keys.

Application signature libraries remain Nimbus JOSE + `java.security` (backend), Android Keystore + `java.security` (Android), CryptoKit/Security (iOS), and mbedTLS (terminal). TLS implementations must meet §8; actual library and SDK support for the non-TCP stream, pinning and the selected TLS/binding profile must be demonstrated (§17).

### Signing strings

Every application signature outside JWS is ECDSA-SHA256 over a **signing string**: UTF-8, fields joined with `|`, exact order, no spaces, integers in decimal without leading zeros, binary values as `b64u`, a missing value as `-`.

| Name | Signed by | String |
|---|---|---|
| `PROOF` | device key | `BLEBK4\|PROOF\|<cb>\|<c>\|<op>\|<act>\|<bid>\|<tid>\|<rid>\|<jti or ->` |
| `RCPT` receipt (unchanged v1) | terminal identity key | `BLEBK1\|RCPT\|<tid>\|<rid>\|<en>\|<op or ->\|<act>\|<bid>\|<dkid>\|<jti or ->\|<ts>\|<tq>` |

`cb` = `b64u(tls-exporter)` in exporter-bound mode (32 bytes before encoding), or the literal `-` in explicitly configured no-exporter mode (§8.3). The field position is always present; `c` = challenge as sent. No custom `HS` signature or handshake hash is used. TLS authenticates the terminal during the handshake; the proof still authenticates the device and authorizes the operation. Receipt signatures, tickets and updates are deliberately unchanged.

---

## 5. Keys and their lifecycle

| Key | Created by | Private part | Public part goes to |
|---|---|---|---|
| Backend ticket key | admin (once, `openssl ecparam -name prime256v1 -genkey`) | Railway secret `BLE_TICKET_PRIVATE_KEY` (PKCS#8 PEM) + `BLE_TICKET_KID` | every terminal at provisioning |
| Next ticket key (rotation only) | admin | `BLE_TICKET_NEXT_PRIVATE_KEY` + `BLE_TICKET_NEXT_KID` | terminals, before switching |
| Terminal identity key | terminal, in setup mode | NVS (not encrypted in the prototype, §10.8) | backend (admin), then app with each ticket; also presented in terminal TLS certificate |
| Device key | app, once per installation and user | Android Keystore (StrongBox if available) / iOS Secure Enclave, non-exportable | backend (`POST /devices`), then terminal inside each ticket |
| TLS ephemeral and traffic keys | TLS library on app and terminal, per connection | TLS context only; released at disconnect; never persisted by application | only standard TLS handshake data is exchanged |

The terminal certificate uses the existing terminal identity public key; a new independent TLS identity key is not required. Certificate generation and loading are defined in §8.2 and §15.1. TLS session keys are distinct from permanent signing keys. The device key has signing purpose only and is not used for ECDH.

### Device key lifecycle (app)

- Key alias: `blebk_device_<userId>`. Purpose: sign. Algorithm: EC P-256, digest SHA-256. **No** user-authentication requirement in v1 (§19 D-S5); unchanged in this revision.
- After login, if no key exists for this user, or `GET /devices` shows it as revoked: create a new key and register it (`POST /devices`, name = device model).
- Logout keeps the key. Uninstalling the app destroys it. The next install creates a new one.
- Registering a 4th active device automatically revokes the user's **oldest** active device (§12.1).

---

## 6. Backend-signed objects

Both are **JWS compact serialization**, `alg: ES256`, signed with the current ticket key. Header: `{"alg":"ES256","kid":"<kid>","typ":"<typ>"}`.

### 6.1 Check-in ticket (`typ: "bk-ticket+jwt"`)

| Claim | Type | Meaning |
|---|---|---|
| `jti` | UUID | ticket ID, single use |
| `bid` | int | booking |
| `rid` | int | resource |
| `tid` | int | terminal of that resource |
| `act` | `"CHECK_IN"` | only value in v1 |
| `dpk` | b64u 65 B | device public key the proof must match |
| `bend` | epoch s | booking end (for overdue handling, §10.4) |
| `iat` | epoch s | issued at |
| `nbf` | epoch s | = `iat` |
| `exp` | epoch s | `min(iat + 1800, bend − 600)` (end of the check-in window, at most 30 min; retained pending lifetime review) |

Tickets are **not stored** in the backend. Every call issues a new ticket with a new `jti`; earlier unused tickets stay valid until their `exp`. The app requests a ticket on demand (§11.1), not through prefetch. The ticket is signed by the backend and is not encrypted separately; it is sent as application data inside TLS.

### 6.2 Terminal update (`typ: "bk-update+jwt"`)

Carries backend acknowledgement and trusted time to one terminal.

| Claim | Type | Meaning |
|---|---|---|
| `tid` | int | target terminal |
| `iat` | epoch s | issue time = trusted time |
| `ack` | int ≥ 0 | highest event number of this terminal the backend has stored **with no gaps** (0 = none) |

No denylist in v1 (§19 D-S6).

---

## 7. BLE transport

### 7.1 Discovery and L2CAP CoC

**Advertising and scanning are defined in [`docs/ble-advertising-and-discovery.md`](../ble-advertising-and-discovery.md)** (the discovery contract). That document remains authoritative for service UUID, advertising packet, Local Name, interval, TX power, app scanning and candidate handling. This contract starts at the BLE connection. For v4, GATT serves only to discover the L2CAP channel; application messages do not use GATT writes or notifications.

| Item | Value |
|---|---|
| Service UUID (BLE Booking Service, advertising and primary GATT service) | `fd698d10-c5c7-429b-9fb3-18a41dd73998` (discovery contract §4) |
| LE_PSM characteristic (read only; proposed new UUID) | `3f596a06-9996-4c2c-86a0-2ab2dcf73531` |
| LE_PSM characteristic value | current 2-byte unsigned LE_PSM, little endian, dynamically allocated in the LE dynamic range `0x0080`–`0x00ff`; read after connecting |
| Data channel | Bluetooth LE L2CAP Credit-Based Connection-Oriented Channel (CoC), one bidirectional channel per session |
| Advertising | as in the discovery contract §5–§6: `ADV_IND` with flags and the service UUID only, a neutral display label (Local Name, set at provisioning, §10.9) in the scan response, interval 100–250 ms, TX power −24 dBm. **No terminal ID in the advertisement.** Used only to find candidates; **never trusted**. |
| Advertising while a central is connected | stopped (one connection at a time) |

The terminal publishes the LE_PSM only after its CoC listener is ready. The LE_PSM is a routing hint, not authenticated identity. The terminal MUST NOT expose the old RX and TX application data characteristics in v4. Bluetooth stack APIs negotiate MTU/MPS and manage segmentation, reassembly and credit-based flow control. The stream adapter MUST handle partial reads/writes and backpressure and must not assume that one TLS write equals one SDU or read.

No pairing or bonding is required. Use the platform's non-pairing CoC configuration (e.g. Android `createInsecureL2capChannel`, iOS `openL2CAPChannel` with a peripheral channel published without link-encryption requirement where supported). In this context, "insecure" refers to the BLE link; **all application messages are protected by mandatory TLS** (§8). There is no plaintext application mode.

### 7.2 Connection sequence (app)

1. Scan as in the discovery contract §7: filter on the service UUID, deduplicate, drop stale candidates, sort by smoothed RSSI. Scan timeout 15 s.
2. Connect to the strongest candidate, or to the one the user picks (timeout 10 s).
3. Discover the service and read the LE_PSM characteristic. Missing or invalid → abort this candidate. Open its LE CoC (timeout 10 s).
4. Start TLS over the channel using the configured profile (§8); authenticate the terminal against the expected backend-provided public key before any application data is sent.
5. Exchange encrypted `HELLO` / `HELLO_ACK` (§8.4) to verify application protocol version, `tid` and `rid`.
6. **Select the right terminal:** authentication failure or ID mismatch → disconnect without sending a ticket, proof, or synchronization data, then try the next candidate. A key mismatch is a possible fake-terminal event; log no sensitive data.
7. No candidate left → "Locker not found" (or the appropriate update/security error if established).

The terminal sends application messages only in response to app messages. No GATT MTU request, CCCD subscription, application chunking or manual credit handling is required by this contract.

### 7.3 Application message delimitation

L2CAP and TLS handle transport segmentation and TLS records, not JSON message boundaries. Keep the existing JSON schemas, using the standard JSON Text Sequences encoding ([RFC 7464](https://www.rfc-editor.org/rfc/rfc7464)) in each direction inside TLS:

```
0x1E || UTF-8 JSON object || 0x0A
```

Send compact single-line JSON (no raw CR/LF within the JSON text), no BOM. The receiver reads incrementally from the decrypted stream, accepts arbitrary read boundaries and multiple complete messages in a read, and enforces the 2048-byte JSON body limit before unbounded allocation. The receiver MUST close on invalid delimiters, invalid UTF-8/JSON, oversized messages or an incomplete message 2 s after its record separator. This is a strict profile of RFC 7464; no skipping malformed records, no custom fragment flags, length fields, counters or per-packet headers. TLS handshake messages are not JSON and do not use this delimiter.

---

## 8. Secure channel

### 8.1 TLS transport and allowed profiles

The app is the TLS client; the offline terminal is the TLS server. Use a maintained TLS implementation supporting a reliable ordered byte stream independent of TCP/IP. The TLS connection MUST run over the L2CAP CoC from §7. Do not send raw JSON, tickets or other application data on that channel outside TLS.

| Profile | Version | Required interoperable cipher suite | Additional requirements |
|---|---|---|---|
| Preferred | TLS 1.3 ([RFC 8446](https://www.rfc-editor.org/rfc/rfc8446)) | `TLS_AES_128_GCM_SHA256` | ECDHE group `secp256r1`, terminal signature `ecdsa_secp256r1_sha256` |
| Compatibility | TLS 1.2 ([RFC 5246](https://www.rfc-editor.org/rfc/rfc5246), [RFC 9325](https://www.rfc-editor.org/rfc/rfc9325)) | `TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256` | ECDHE group `secp256r1`, ECDSA/SHA-256 server signature, Extended Master Secret ([RFC 7627](https://www.rfc-editor.org/rfc/rfc7627)) MUST be negotiated, secure renegotiation support ([RFC 5746](https://www.rfc-editor.org/rfc/rfc5746)); actual renegotiation and compression disabled |

- TLS 1.3 SHOULD be enabled and preferred wherever supported. TLS 1.2 MAY be enabled explicitly as a compatibility option after the spike confirms its parameters. Use the TLS library's normal version negotiation with the configured allowed versions and downgrade protections; never retry a failed handshake with a weaker configuration. If no permitted version/suite is available, close the connection. TLS 1.0, TLS 1.1, unauthenticated TLS, plaintext, static RSA/ECDH key exchange and non-AEAD cipher suites are forbidden. For the prototype, restrict cipher suites to those specified above.
- Server authentication uses the terminal's identity key (§8.2). TLS client certificates are not required: the existing device-key challenge-response (§9.4) remains the application authentication mechanism.
- Use a fresh full handshake for each CoC; disable session resumption, PSK-only handshakes and TLS 0-RTT early data. Never process a booking message before handshake authentication completes.
- On TLS handshake failure, fatal alert, integrity failure or premature end of stream, close the connection. An interrupted operation after proof transmission follows §11.3.
- Release TLS contexts and transient secrets at disconnect. No traffic key, private ephemeral key or TLS session ticket is stored in application storage or logs.
- Channel-binding mode is a separate deployment setting (§8.3); TLS 1.2 does not by itself imply that the exporter is disabled.

### 8.2 Terminal authentication and certificate provisioning

The terminal presents a self-signed X.509 certificate containing its existing P-256 terminal identity public key. Generate the certificate locally using a standard library and the existing terminal identity private key, during setup (or recreate it locally from that same key when required). Use a non-CA leaf, digital-signature key usage, and TLS server authentication extended key usage. Use the trusted provisioning time as `notBefore` and provision a certificate validity period suitable for the prototype (proposed: 10 years); renew through setup before expiry without changing the identity key. The terminal does not contact a CA or the Internet.

The app obtains the expected terminal public key from the authenticated HTTPS backend response (§12.2), and retains it for the same booking's check-out or recovery. Before TLS is considered authenticated, the TLS verifier MUST:

1. Validate the certificate's encoding, P-256 public key and intended server usage, and its validity interval using the smartphone clock.
2. Extract the certificate SubjectPublicKeyInfo EC point, convert it to the canonical 65-byte SEC1 form (§3.2), and compare it with the exact expected backend-provided key for the target terminal and resource.
3. Require normal TLS verification of the server's proof of private-key possession and handshake integrity: `CertificateVerify` and `Finished` in TLS 1.3; the signed ECDHE `ServerKeyExchange` and `Finished` in TLS 1.2. A matching certificate alone is not proof of possession.

Trust is scoped to that expected key and booking, not to arbitrary self-signed certificates, public DNS names, public CAs or an advertised BLE identifier. An unknown or mismatched key MUST abort the handshake. Never use an unconditional trust manager, disable authentication, accept a user bypass, or trust a key first learned from the BLE peer. Any certificate exception policy must implement this exact pin-based trust model. The backend's key registration and receipt verification formats do not change.

### 8.3 Channel binding for device proof

Two explicitly configured modes are permitted, independently of the TLS version. The default and recommended mode is `EXPORTER_BOUND`. For prototype compatibility only, `NO_EXPORTER` MAY be selected if the chosen library/SDK cannot provide the standard exporter. The app and terminal MUST use the same deployment configuration, agreed before connecting (e.g. matching build settings). Do not negotiate the mode in HELLO, accept it from the peer, or switch it automatically following any handshake, exporter or proof failure. Mixed configurations MUST fail proof verification. No additional message or backend object is introduced.

**`EXPORTER_BOUND`:** after the authenticated full TLS handshake, both endpoints compute the standard `tls-exporter` channel binding from [RFC 9266](https://www.rfc-editor.org/rfc/rfc9266), using the TLS library's exporter API. For TLS 1.2 the negotiated Extended Master Secret is required (§8.1).

| Exporter parameter | Value |
|---|---|
| Label | `EXPORTER-Channel-Binding` |
| Context | empty byte string (present) |
| Output length | 32 bytes |

`cb = b64u(exported bytes)` is used in the `BLEBK4|PROOF|…` signing string (§4). It is computed independently by each endpoint, never accepted from a peer field, and discarded at disconnect. If the exporter fails in this mode, close the connection before application messages. No custom transcript hash, HKDF implementation or TLS traffic-key extraction is permitted.

**`NO_EXPORTER`:** both endpoints use the literal ASCII `-` as `cb` in the same signing string. The proof still covers the random 32-byte challenge, operation, action, booking, terminal, resource and ticket ID. The terminal MUST keep the outstanding challenge and its authorization context only in the current authenticated TLS connection state, reject expired, reused or mismatched challenges, consume the challenge on the first proof attempt and clear it on disconnect. The peer cannot provide or override `cb`. This prevents ordinary recorded-proof replay but does not provide cryptographic channel binding; live cross-session proof forwarding is a documented residual risk (§1). It does not weaken the mandatory TLS encryption, terminal authentication or device-key signature requirements.

Both modes MUST use the same `PROOF` JSON schema and signing-string field order. The receiver verifies only the configured mode, never both. With exporter binding a proof also covers the specific TLS channel; without it, rejection of a recorded proof in another connection relies on the fresh challenge and its session-local state. Neither mode proves physical distance.

### 8.4 Encrypted protocol identification

After TLS completes, the app sends `HELLO` and the terminal answers `HELLO_ACK` as ordinary TLS-protected JSON messages. These messages negotiate no keys and perform no custom cryptographic handshake.

| Message | Field | Type / rule |
|---|---|---|
| `HELLO` | `t` | `"HELLO"` |
| `HELLO` | `v` | integer `4` (BLE protocol version) |
| `HELLO_ACK` | `t` | `"HELLO_ACK"` |
| `HELLO_ACK` | `v` | integer `4` |
| `HELLO_ACK` | `tid`, `rid` | terminal's provisioned IDs |

The app MUST check `v`, `tid` and `rid` against the expected values before sending any other application message. Unsupported `v` → encrypted `ERROR` with `UNSUPPORTED_VERSION`, then close. A TLS authentication failure produces no application response. The old `epk`, `n`, `sig`, `HS`, `th`, custom key derivation, custom AEAD nonce/counter and plaintext-development mode are removed from the active contract.

### 8.5 Implementation acceptance

Use the TLS library's stream integration (e.g. Android `SSLEngine` with exporter support where available; an iOS TLS library capable of operating over `CBL2CAPChannel` streams; ESP32 mbedTLS with custom I/O callbacks or an equivalent supported TLS implementation). These are candidates, not verified integrations. The actual SDK/library versions MUST demonstrate at least one permitted TLS version, custom transport, exact public-key pinning, certificate handling, the selected proof mode and bounded resource use on the chosen hardware (§17).

Prefer TLS 1.3 with `EXPORTER_BOUND`. If TLS 1.3 or exporter support is unavailable, the team MAY explicitly choose the restricted TLS 1.2 profile and/or `NO_EXPORTER` as independently justified by spike results. Record the selected TLS versions and proof mode, library versions and limitations, and configure both endpoints consistently before acceptance. No platform is required to implement both TLS versions or both proof modes if its chosen common profile passes acceptance. Do not silently change profiles after a failure, bypass certificate validation or reintroduce proprietary encryption. If no permitted interoperable TLS profile is demonstrated, implementation acceptance remains blocked.

---

## 9. Messages after the TLS handshake

### 9.1 Sequence

```
App                                       Terminal
 │── BLE connection / PSM discovery ─────────▶│
 │══ L2CAP CoC + TLS     ═════════════════════│   app authenticates pinned terminal key
 │══ HELLO (v=4) ═══════════════════════════▶│
 │◀══════════════════════ HELLO_ACK ═════════│   verify tid/rid/version
 │══ UPDATE (signed backend update) ════════▶│   optional; no receipts
 │◀════════════════════ UPDATE_RESULT ══════│
 │══ AUTH_REQ (CHECK_IN | CHECK_OUT | QUERY) ▶│
 │◀════════════════════════ CHALLENGE ═══════│   or ERROR → close
 │══ PROOF ═════════════════════════════════▶│   fresh device proof (exporter if enabled)
 │◀══════════ RESULT or ERROR(STORAGE_FULL) ═│   valid proof → authorized SYNC
 │══ SYNC ══════════════════════════════════▶│   authorized courier only
 │◀══════════════════════ SYNC_RESULT ══════│   signed receipt JSON
 │   HTTPS upload → signed acknowledgement  │
 │══ UPDATE (signed acknowledgement) ═══════▶│
 │◀════════════════════ UPDATE_RESULT ══════│   repeat SYNC/UPDATE as needed
 │── close TLS / CoC / BLE ──────────────────│
```

All application messages are inside TLS. The app SHOULD send the latest signed UPDATE before authorization. After a valid proof, successful RESULT or STORAGE_FULL permits courier synchronization for the remainder of this session. Other application errors close the connection. There is one AUTH_REQ per session; synchronization does not execute another booking action. After freeing capacity, reconnect and retry with the same operation ID. No separate SYNC authorization request, grant or backend endpoint is needed.

### 9.2 `UPDATE` / `SYNC`

**UPDATE (before or after device proof):**

| Message | Field | Type / meaning |
|---|---|---|
| `UPDATE` | `t` | `"UPDATE"` |
| `UPDATE` | `update` | required JWS `bk-update+jwt` (§6.2) |
| `UPDATE_RESULT` | `t` | `"UPDATE_RESULT"` |
| `UPDATE_RESULT` | `status` | `"APPLIED"` or `"IGNORED"` |

Validate the signature, expected type/key, own terminal ID, integer fields and clock/ack rules (§10.6). Invalid/stale updates are ignored without state change. The response contains no receipt, booking ID, event details or clock state. Anyone with an established TLS session may deliver a signed UPDATE before device proof: the backend signature authorizes the update, not the phone. Never accept an acknowledgement greater than the terminal's highest committed event number. Return APPLIED only after durably applying the update; no queue deletion without a verified signed acknowledgement. An equal, already-applied valid update may be acknowledged as APPLIED idempotently.

**SYNC (only in AUTHORIZED_SYNC):**

| Message | Field | Type / meaning |
|---|---|---|
| `SYNC` | `t` | `"SYNC"` |
| `SYNC_RESULT` | `t` | `"SYNC_RESULT"` |
| `SYNC_RESULT` | `receipts` | array of 0–3 signed receipt objects (§9.6), oldest unacknowledged first, within §3.4 |

SYNC has no update, grant, cursor or booking filter. `receipts: []` means the queue is empty. Do not skip older entries; truncate the batch to fit the message limit. A queue read/serialization failure MUST NOT be represented as an empty queue: return `STORAGE_ERROR`, close and retain the queue. After HELLO, pre-proof SYNC returns `NOT_AUTHENTICATED` and closes without disclosing receipts; before HELLO, the normal message-order checks apply. The receiver may read other users' pending receipt contents (accepted prototype limitation, §1); signatures remain unchanged and TLS is mandatory.

The app verifies the terminal signature and terminal/resource IDs of each courier receipt without requiring its booking or device ID to match the caller. Persist before uploading via the existing endpoint (§12.3). Relay the returned signed UPDATE and request the next batch on the same authenticated session. If acknowledgement cannot advance past at least the oldest event in the returned batch, or the update is not confirmed, stop rather than loop; retain the records and resume/reconcile later (§11.4). Never remove receipts merely because they were transmitted. SYNC/UPDATE never create booking events or issue latch commands. No independent grant is issued: an authorized session requires an existing CHECK_IN, CHECK_OUT or QUERY proof, including valid proof for STORAGE_FULL.

### 9.3 `AUTH_REQ`

| Field | Type | CHECK_IN | CHECK_OUT | QUERY |
|---|---|---|---|---|
| `t` | `"AUTH_REQ"` | ✓ | ✓ | ✓ |
| `op` | UUID | ✓ | ✓ | ✓ (of the original operation) |
| `act` | string | `"CHECK_IN"` | `"CHECK_OUT"` | `"QUERY"` |
| `ticket` | JWS | required | – | – |
| `bid` | int | – | required | – |

**Retry of a known operation (idempotency).** Applies to CHECK_IN and CHECK_OUT only (QUERY never changes anything and is not a retry). If `op` is already in the op log, the terminal does **not** run the checks of the table below. Instead, in this order:
1. CHECK_IN only: the ticket must pass §10.2 steps 1–3 and 6 (signature, `kid`, `typ`, `act`, own `tid`/`rid`, valid `dpk`), so the comparison never relies on unverified claims. A forged ticket therefore gets `TICKET_INVALID`, not `OP_CONFLICT`. Its time window and `jti` are **not** checked: a retry may carry the old (expired or used) ticket or a new one.
2. Compare the request with the saved operation: `act`, `bid` (CHECK_IN: from the ticket; CHECK_OUT: the `bid` field) and, for CHECK_IN, `dkid(dpk)` of the ticket. Different → `OP_CONFLICT`.
3. Equal → `CHALLENGE`. The `PROOF` is verified with the device key saved with the operation (its `jti` field is the `jti` of the ticket sent in **this** `AUTH_REQ`, which may be a new ticket); then §10.3 step 1 returns the saved receipt of that operation; other pending receipts are retrieved by SYNC.

This makes "retry with the same `op`" (§9.7: `TICKET_EXPIRED`, `CHALLENGE_EXPIRED`, `DOOR_OPEN`, `STORAGE_ERROR` …) return the saved receipt instead of `TICKET_USED`, `ALREADY_STARTED` or `NO_ACTIVE_LOAN`.

Checks **before** the challenge for a **new** `op` (failure → `ERROR`, end):

| act | Checks in this order |
|---|---|
| CHECK_IN | §10.2 steps 1–6 (including the clock check); do not check queue capacity before proof. Local action conditions, including unused `jti`, loan state and capacity, are checked in §10.3 after proof. |
| CHECK_OUT | active loan exists and is `bid` |
| QUERY | `op` exists in the op log (else `NOT_FOUND`) |

### 9.4 `CHALLENGE` / `PROOF`

| Message | Field | Type | Rule |
|---|---|---|---|
| `CHALLENGE` | `t`, `c` | `"CHALLENGE"`, b64u 32 B | new random value, valid **10 s**, scoped to this TLS connection state, deleted after one use, on disconnect and on expiry |
| `PROOF` | `t`, `op`, `sig` | `"PROOF"`, UUID, b64u 64 B | device signature over `PROOF` string (§4), using the locally configured `cb` value (§8.3); `op` MUST equal the `AUTH_REQ` `op`, otherwise `BAD_MESSAGE` |

Verification key: `dpk` from the ticket (CHECK_IN); the device key saved with the loan (CHECK_OUT) or with the operation (QUERY). For QUERY, the `PROOF` string uses `act = QUERY`, `bid` of the saved operation and `jti = -`. Consume the challenge on the first proof attempt, successful or not. Neither the ticket nor TLS authentication of the terminal substitutes for the device's signature. A verified proof for a previously saved operation uses that operation's device key; the same courier access rule applies even if the historical ticket has expired, as permitted by the retry rules in §9.3. Proof does not authorize any additional booking action.

### 9.5 `RESULT`

| Field | Type | Meaning |
|---|---|---|
| `t` | `"RESULT"` | |
| `receipt` | receipt | the receipt of this operation (new, or the saved one) |

Only the authenticated operation receipt is returned. Any accompanying AUTO_END is retained in the queue and returned through authorized SYNC (§10.4). RESULT enters AUTHORIZED_SYNC.

### 9.6 Receipt

Receipt format and signing string are unchanged from Contract v1. The receipt is signed with the terminal identity key so it remains independently verifiable by the backend after TLS ends.

| Field | Type | Meaning |
|---|---|---|
| `v` | int | `1` (receipt schema version, independent of BLE transport version) |
| `tid`, `rid` | int | terminal, resource |
| `en` | int | event number |
| `op` | UUID or `"-"` | operation (`"-"` for `AUTO_END`) |
| `act` | `"CHECK_IN"` \| `"CHECK_OUT"` \| `"AUTO_END"` | event type |
| `bid` | int | booking |
| `dkid` | string | device key of the loan |
| `jti` | UUID or `"-"` | ticket (CHECK_IN only) |
| `ts` | epoch s | terminal time of the event |
| `tq` | `"T"` \| `"U"` | time quality: trusted / untrusted |
| `sig` | b64u 64 B | terminal identity key over `RCPT` string |

The app MUST verify `sig` with the cached terminal key and that `op`, `act`, `bid`, `tid` match its request. Only then it shows success. For QUERY, match the recovered receipt to the original action, not to `QUERY`.

### 9.7 `ERROR`

| Field | Type |
|---|---|
| `t` | `"ERROR"` |
| `code` | string, table below |

Every application `ERROR` ends the connection (terminal disconnects after 2 s), **except STORAGE_FULL after a valid proof**, which enters AUTHORIZED_SYNC. STORAGE_FULL is a definitive rejection of this attempt (no new event or latch command), but permits a retry of the same operation after successful synchronization. The Final column is an app-side classification, not an extra wire field. A final rejection of the current attempt and permission to retry are distinct; a prior unknown operation is not resolved by a later attempt's unrelated rejection. TLS failure before application authentication closes the connection without an application error.

| Code | When | Final | App reaction | App text key |
|---|---|---|---|---|
| `UNSUPPORTED_VERSION` | `v` unknown | yes | stop | `ble.error.update_required` |
| `BAD_MESSAGE` | unparseable, wrong order, wrong `t`, missing field | yes | stop, log | `ble.error.generic` |
| `TICKET_INVALID` | signature, `kid`, `typ`, `act` or format wrong | yes | new ticket once, then stop | `ble.error.ticket_invalid` |
| `TICKET_NOT_YET_VALID` | `now < nbf − 30` | yes | wait, new ticket | `ble.error.too_early` |
| `TICKET_EXPIRED` | `now > exp + 30` | yes | new ticket from backend, same `op` | `ble.error.ticket_expired` |
| `WRONG_TERMINAL` | `tid`/`rid` mismatch | yes | stop | `ble.error.wrong_locker` |
| `TICKET_USED` | `jti` already used | yes | new ticket, same `op` | `ble.error.ticket_expired` |
| `CHALLENGE_EXPIRED` | `PROOF` after 10 s | no | reconnect, same `op` | `ble.error.timeout` |
| `PROOF_INVALID` | signature wrong | yes | stop, log | `ble.error.generic` |
| `RESOURCE_IN_USE` | another loan active and not overdue | yes | stop | `ble.error.in_use` |
| `ALREADY_STARTED` | `bid` was checked in here with another `op` | yes | QUERY with the old `op` if known | `ble.error.already_checked_in` |
| `NO_ACTIVE_LOAN` | CHECK_OUT without matching loan | yes | stop | `ble.error.no_active_loan` |
| `DOOR_OPEN` | CHECK_OUT with door open, or CHECK_IN while an overdue loan's door-open warning is active (§10.4) | no | "close the door", same `op` | `ble.error.door_open` |
| `TIME_UNTRUSTED` | clock UNTRUSTED (§10.6) | no | get latest signed update, reconnect with UPDATE; if still untrusted, maintenance (§10.6) | `ble.error.terminal_time` |
| `OP_CONFLICT` | `op` reused with other details | yes | stop, log | `ble.error.generic` |
| `NOT_FOUND` | QUERY: nothing saved for `op` | conditional (§11.3) | reconcile before retry if history may have been pruned | – |
| `BUSY` | another state-changing action is running | no | retry after 2 s | `ble.error.busy` |
| `RATE_LIMITED` | too many failures (§10.1) | no | retry after 60 s | `ble.error.busy` |
| `STORAGE_FULL` | after valid proof: new CHECK_IN at ≥ 190, or insufficient capacity for a new CHECK_OUT / required event(s) | yes (this attempt) | keep TLS open; SYNC, relay signed UPDATE, reconnect and retry same `op` | `ble.error.terminal_full` |
| `STORAGE_ERROR` | operation save failed, or SYNC storage/read failure | no | operation: treat as **unknown**, QUERY same `op`; sync: preserve verified operation result and retry/report sync failure | `ble.error.unknown_result` |
| `NOT_AUTHENTICATED` | SYNC before successful device proof | yes | close; establish authorized session | `ble.error.generic` |

---

## 10. Terminal behaviour

### 10.1 Session state machine

| State | Accepts | On valid message / event | On timeout | On anything else |
|---|---|---|---|---|
| `ADVERTISING` | BLE connection | → `AWAIT_COC` (stop advertising) | – | – |
| `AWAIT_COC` | one L2CAP CoC connection to published PSM | → `TLS_HANDSHAKE` | 10 s → disconnect | reject extra channels |
| `TLS_HANDSHAKE` | TLS handshake records only | successful full handshake + configured binding initialization → `AWAIT_HELLO` | 10 s → disconnect | TLS failure → disconnect |
| `AWAIT_HELLO` | encrypted `HELLO` | send `HELLO_ACK` → `READY` | 5 s → disconnect | encrypted `ERROR` → `CLOSING` |
| `READY` | `UPDATE` (once before proof), `AUTH_REQ` | `UPDATE` → `UPDATE_RESULT`, stay; `AUTH_REQ` checks ok → `CHALLENGE` → `AWAIT_PROOF`; checks fail → `ERROR` → `CLOSING` | 15 s idle → disconnect | pre-proof `SYNC` → `NOT_AUTHENTICATED` → `CLOSING`; otherwise `BAD_MESSAGE` → `CLOSING` |
| `AWAIT_PROOF` | `PROOF` | valid proof → `PROCESSING`; invalid proof → `ERROR` → `CLOSING` | 10 s → `CHALLENGE_EXPIRED` → `CLOSING` | pre-proof `SYNC` → `NOT_AUTHENTICATED` → `CLOSING`; otherwise `BAD_MESSAGE` → `CLOSING` |
| `PROCESSING` | nothing | successful booking/QUERY → `RESULT` → `AUTHORIZED_SYNC`; post-proof `STORAGE_FULL` → `AUTHORIZED_SYNC`; other error → `CLOSING` | – | ignored |
| `AUTHORIZED_SYNC` | `SYNC`, `UPDATE`, peer close | `SYNC` → `SYNC_RESULT` (signed receipt objects); `UPDATE` → `UPDATE_RESULT`; stay; peer close → `CLOSING` | 15 s idle or overall limit → close | second `AUTH_REQ`/`PROOF` or other message → `BAD_MESSAGE` → `CLOSING` |
| `CLOSING` | nothing | flush TLS output, send `close_notify` if possible, close CoC and BLE | 2 s → disconnect → `ADVERTISING` | ignored |

- Whole BLE connection max **60 s**; phase timeouts are bounded by this overall limit. No new operations after timeout. If atomic processing has started, complete or recover the durable transaction consistently, regardless of the transport state.
- TLS handshake failure, fatal TLS alert or integrity failure in any state → disconnect immediately, no application answer. Malformed decrypted records follow §7.3. Clear the challenge, courier authorization and TLS session state on disconnect. A new connection always needs its own proof; a second AUTH_REQ is not permitted in AUTHORIZED_SYNC. Only RESULT or STORAGE_FULL following valid proof enters AUTHORIZED_SYNC; other errors close.
- **Rate limit:** 5 `TICKET_*`/`PROOF_INVALID`/`BAD_MESSAGE`/`NOT_AUTHENTICATED` errors within 60 s → block for 60 s. During the block the terminal still accepts the connection, completes TLS and answers the encrypted `HELLO` with `HELLO_ACK` (so the app can verify it), then answers the **first subsequent application message** with `RATE_LIMITED` and disconnects. Bound handshake resources and connection duration independently; no unauthenticated application errors are sent.
- Only one connection at a time. All BLE callbacks only enqueue events; the main loop processes them (T-016 design).

### 10.2 Ticket verification (CHECK_IN)

In this order, first failure wins:
1. JWS format, `alg`, `typ`, known `kid`, signature → else `TICKET_INVALID`.
2. `act == CHECK_IN` → else `TICKET_INVALID`.
3. `tid`, `rid` are own → else `WRONG_TERMINAL`.
4. Clock TRUSTED → else `TIME_UNTRUSTED`.
5. `nbf − 30 ≤ now` → else `TICKET_NOT_YET_VALID`; `now ≤ exp + 30` → else `TICKET_EXPIRED`.
6. `dpk` valid point → else `TICKET_INVALID`.

### 10.3 Processing after a valid proof (atomic)

1. `op` in the op log?
   - QUERY → resend only the saved receipt for that operation; no new event, no latch command;
   - CHECK_IN / CHECK_OUT with same `bid`, `act`, `dkid` → resend the **saved receipt**, no new event, no latch command;
   - otherwise → `OP_CONFLICT`.
   - QUERY with no saved operation → `NOT_FOUND`; never create an event for QUERY.
2. For a new CHECK_IN, re-check the ticket time and trusted clock (§10.2). For new CHECK_OUT, ensure the active loan still matches the authenticated device and booking. Then check queue capacity **after the valid proof and after the idempotency lookup**, before other mutable action conditions: if the queue has ≥ 190 events for CHECK_IN, or the required event(s) would exceed the hard limit of 200, return STORAGE_FULL and enter AUTHORIZED_SYNC without changing loan state, consuming `jti`, allocating an event number or moving the latch. CHECK_IN may need two event slots (AUTO_END + CHECK_IN); CHECK_OUT needs one. A QUERY or retry of a committed operation does not need a new slot and MUST still return its saved receipt at full capacity. The reserved capacity is for completion of active loans. After the capacity check, enforce the remaining local conditions:

| act | Condition | Error |
|---|---|---|
| CHECK_IN | `jti` not used | `TICKET_USED` |
| CHECK_IN | `bid` never checked in here | `ALREADY_STARTED` |
| CHECK_IN | no active loan, **or** active loan is overdue (§10.4) and the door is stably closed (fallback, §10.4) | `RESOURCE_IN_USE` (loan not overdue, or clock UNTRUSTED) |
| CHECK_IN | no door-open warning active (§10.4) | `DOOR_OPEN` |
| CHECK_IN | no pending automatic end that could not be committed (`AUTO_END_PENDING`, §10.4) | `RESOURCE_IN_USE` |
| CHECK_OUT | active loan is `bid`, proof made with its device key | `NO_ACTIVE_LOAN` |
| CHECK_OUT | door contact closed | `DOOR_OPEN` |

3. Build the receipt(s): next `en` (and `en+1` if an `AUTO_END` comes first), `ts = now`, `tq`; sign using the unchanged `RCPT` string (§4).
4. **One atomic write:** loan state + event(s) + receipt(s) + op log entry + used `jti`.
5. **Only after the write succeeded:** latch command, feedback, `RESULT`.
6. Write failed → `STORAGE_ERROR`, no latch command.

### 10.4 Loans, overdue and AUTO_END

- Loan record: `bid`, `dkid`, `dpk`, `op`, `start` (= receipt `ts`), `bend` (from ticket). The loan record is the only persisted loan state; everything below is derived from it, the trusted clock and the door contact.
- A loan is **overdue** when the clock is TRUSTED and `now > bend + 900` (15 min grace). With an UNTRUSTED clock a loan is never overdue: no AUTO_END, no warning.
- **Stably closed** means the door contact has reported *closed* continuously for the debounce time of the door contact (`kDoorStableMs`, 500 ms in the firmware). The terminal re-reads the contact immediately before committing an AUTO_END.

**Time-triggered AUTO_END.** The terminal ends an overdue loan by itself; it does not wait for a CHECK_IN of another booking and does not need a connected phone. The main loop evaluates the loan at least once per second, only between other atomic operations (the same single-threaded event loop serializes it with BLE processing, §10.1).

| Loan state (derived) | Condition | Action | Next state |
|---|---|---|---|
| `NONE` | no loan record | – | `NONE` |
| `ACTIVE` | loan exists, not overdue (or clock UNTRUSTED) | – | `ACTIVE` |
| `ACTIVE` | overdue, door stably closed | commit AUTO_END (below) | `NONE` |
| `ACTIVE` | overdue, door open | start door-open warning (§10.7) | `OVERDUE_DOOR_OPEN` |
| `OVERDUE_DOOR_OPEN` | door becomes stably closed | stop warning, commit AUTO_END | `NONE` |
| `OVERDUE_DOOR_OPEN` | clock becomes UNTRUSTED | stop warning | `ACTIVE` |
| `ACTIVE`, `OVERDUE_DOOR_OPEN` | valid CHECK_OUT of the loan (door closed, §10.3) | normal check-out; no AUTO_END | `NONE` |
| `ACTIVE`, `OVERDUE_DOOR_OPEN` | AUTO_END commit fails (no event slot, write error) | latch unchanged, no event; retry every 60 s and after every applied UPDATE | `AUTO_END_PENDING` |
| `AUTO_END_PENDING` | retry commits | as below | `NONE` |

**Commit of an AUTO_END** (exactly once per loan):
1. Build the event: next `en`, `act = AUTO_END`, `op = -`, `jti = -`, the loan's `bid` and `dkid`, `ts = now` (the commit time, not `bend + 900`), `tq = T`; sign it with the unchanged `RCPT` string (§4).
2. **One atomic write** (§10.5): event + receipt into the queue and removal of the loan record. A loan can therefore produce at most one AUTO_END: after the write there is no loan left to end, before it nothing has been recorded.
3. **Only after the write succeeded:** lock the latch, then feedback (§10.7). The receipt waits in the pending queue and is delivered by the next authorized SYNC (§9.2), in the current session if one is in AUTHORIZED_SYNC.
4. Capacity: AUTO_END needs one event slot and may use the reserved capacity up to the hard limit of 200, like CHECK_OUT (§3.4). Without a free slot the state becomes `AUTO_END_PENDING`; synchronization frees slots.

**Restart recovery.** At boot the terminal reads the persisted loan record and drives the latch from it: no loan → locked; loan → released (as during any loan). Because the latch is set only after the atomic write, a restart between write and latch command leaves no loan and locks the latch at boot; a restart before the write leaves the loan, and the AUTO_END is evaluated again once the clock state is known. The warning state is never persisted; it is recomputed from loan, clock and door. No AUTO_END is created twice or lost.

**Door-open warning.** While `OVERDUE_DOOR_OPEN`, the terminal signals periodically (§10.7). The warning is **non-blocking**: it is driven by timers in the main loop, never by delays, so BLE connections, CHECK_OUT, SYNC and UPDATE continue to work. The latch stays released (the door is open anyway); the terminal cannot detect whether the item was returned.

**Re-entry prevention.** After the AUTO_END the latch is locked and the loan record is gone: a CHECK_OUT for that booking gets `NO_ACTIVE_LOAN`, and a new CHECK_IN for the same booking gets `ALREADY_STARTED` (the backend also issues no ticket after `bend − 600`, D-S3). Only a valid CHECK_IN for another booking opens the compartment again.

**New check-ins** while a loan is unresolved (§10.3): `RESOURCE_IN_USE` while the loan is `ACTIVE` or `AUTO_END_PENDING`; `DOOR_OPEN` while the door-open warning is active. As a fallback, if a valid CHECK_IN for another booking is processed when the loan is already overdue and the door is stably closed but the main loop has not yet committed the AUTO_END, both events are written in the **same** atomic write (AUTO_END with `en`, CHECK_IN with `en + 1`), and RESULT returns only the CHECK_IN receipt; the AUTO_END receipt is delivered by SYNC.

- **Booking end known to the terminal.** The terminal learns `bend` only from the ticket at check-in and never receives a later change. Up to 0.9 this was harmless, because an overdue loan only ended at the next check-in and the backend never issues a ticket for an overlapping booking. With the time-triggered AUTO_END (0.10) the terminal acts on `bend` by itself, so it must be the final booking end. This holds because the backend allows extending or cancelling a booking only until 10 min before the start (`CHANGE_WINDOW_CLOSED`), and tickets are issued only from then on (D-S3): every ticket carries the final end. **If extensions during use are allowed later**, the terminal must learn the new end, for example through a field in the backend-signed UPDATE; otherwise it would end extended loans too early.

### 10.5 Storage

| Data | Where | Rule |
|---|---|---|
| Identity key, TLS certificate, backend keys, `tid`, `rid`, label, provisioned flag | NVS (encrypted only in production, §10.8) | written only in setup mode; TLS certificate contains the identity public key |
| Loan, event log with receipts, op log, used `jti`s | LittleFS (on encrypted flash only in production, §10.8) | atomic: write temp file, `fsync`, rename |
| `lastSeenTime`, last update `iat`, `ack` | NVS | `lastSeenTime` every 60 s and with every event |
| TLS connection state, ephemeral keys, channel binding, outstanding challenge | RAM / TLS context | released on disconnect; never persisted |

Events `≤ ack` are deleted from the queue but stay in the op log until it is pruned (§3.4). An acknowledged operation may eventually be absent from the local op log; see §11.3 before interpreting `NOT_FOUND`.

### 10.6 Clock

- Source: DS3231 (UTC).
- At boot: `RTC < lastSeenTime`, RTC oscillator-stop flag, or missing/corrupt trusted-time state → **UNTRUSTED**. Otherwise TRUSTED under the RTC assumptions.
- UNTRUSTED: CHECK_IN refused (`TIME_UNTRUSTED`), loans never overdue. CHECK_OUT and QUERY work; their receipts carry `tq = U`.
- Terminal update with valid signature, own `tid` and `iat ≥` last accepted `iat`:
  - apply `ack = max(ack, update.ack)` only if `0 ≤ update.ack ≤ lastEvent`; otherwise ignore the entire update. Persist the acknowledgement before deleting queue entries; after reboot, cleanup uses the persisted value;
  - if UNTRUSTED: restore trusted time only under the clock recovery policy below; do not infer freshness merely from a valid signature;
  - if TRUSTED and `iat > now`: set the clock forward to `iat`;
  - a TRUSTED clock is **never moved backwards** by an update. Updates may be old when they arrive, so they cannot correct a clock that runs fast; the DS3231 drift (±2 ppm, about 1 min per year) does not need it;
  - store `iat`.
- **Existing clock recovery limitation (acceptance-review item):** signed updates are not session-bound and may be replayed. A stale signed `iat` is not evidence of current time. If RTC or persisted time is lost or rollback is detected, fail closed for new CHECK_IN until trusted time can be restored through authorized local provisioning/maintenance, or a separately validated freshness policy. A valid signed acknowledgement may still be applied without restoring clock trust. This conservative recovery rule avoids accepting expired tickets on a rolled-back clock; the team must validate RTC/retention behaviour and may specify a fresh-time recovery protocol separately. At boot, a detected RTC oscillator-stop flag or missing/corrupt trusted-time state MUST also mark the clock UNTRUSTED.
- TLS server authentication must not depend on an Internet time lookup by the terminal. The app checks certificate validity using its own clock (§8.2); local ticket-time checks remain separate.

### 10.7 Hardware behaviour and feedback

| Situation | Latch | LED | Buzzer |
|---|---|---|---|
| Idle, no loan | locked | off (green blink every 5 s = alive) | – |
| CHECK_IN success | release, stays released during the loan | green 3 s | 1 short |
| CHECK_OUT success | lock | green 3 s | 1 short |
| Any rejection | unchanged | red 2 s | 3 short |
| `DOOR_OPEN` | unchanged | yellow 3 s | 2 long |
| Overdue loan, door open (warning, §10.4) | unchanged (released) | yellow blink every 1 s | 2 long every 30 s, until the door is stably closed |
| AUTO_END committed (§10.4) | lock | green 3 s | 1 short |
| New CHECK_IN refused because of an unresolved loan or warning | unchanged | red 2 s | 3 short |
| Clock UNTRUSTED, queue ≥ 190 or `AUTO_END_PENDING` | – | yellow blink every 5 s | – |
| Setup mode | locked | blue steady | – |

The door contact alone never starts or ends a loan.

### 10.8 Hardening

- **No flash encryption and no NVS encryption in the prototype** (D-S15). The SDK of the board package does not enable them, and enabling them changes eFuses irreversibly.
  - **Known limit:** someone who opens the box and connects a USB cable can read the flash, including the terminal identity key. With it they could impersonate this terminal in TLS and forge receipts for its resource. TLS does not repair a compromised identity key.
  - **Mitigations in the prototype:** the terminal sits inside the locked box; the backend records booking conflicts and audits rejected signatures (§13.2); an admin sets a suspected terminal to `REMOVED` (§15.2), after which all its receipts are rejected, and provisions a new key.
  - **Production:** enable flash encryption and NVS encryption in release mode together with secure boot, on a board configuration that supports it.
- Never log keys, tickets, proofs, challenges, TLS session keys, channel bindings, signatures or receipt contents. Serial output in normal mode: state changes and error codes only.
- No plaintext BLE application mode, including development builds. Unit tests may mock the transport locally; hardware interoperability tests exercise real TLS. Never disable certificate pinning for real authorization.

### 10.9 Provisioning over USB serial

Setup mode is selected during boot by the **setup input**: a setup button held down, or in the prototype (the box has no button) a **jumper wire from the setup pin to GND** (planned: D4; the pin is fixed in the terminal wiring documentation). Without it the terminal boots normally; the input is only read at boot. Both need physical access inside the box. Serial 115200 baud, one JSON object per line. This provisioning interface is separate from BLE.

| Command | Allowed when | Answer |
|---|---|---|
| `{"cmd":"status"}` | always | `{"provisioned":bool,"tid":int\|null,"rid":int\|null,"label":string,"lastEvent":int,"ack":int,"unacked":int,"clock":"TRUSTED"\|"UNTRUSTED","fw":"x.y.z","proto":4}` |
| `{"cmd":"keygen"}` | setup mode, not provisioned | `{"publicKey":"<b64u>"}` (creates the key if none exists, otherwise returns the existing one) |
| `{"cmd":"provision","bundle":{…},"label":"Box 01"}` | setup mode; if already provisioned, only with the same `terminalId` (backend key update, §15.3) | `{"ok":true}` or `{"ok":false,"error":"<reason>"}`. Generate or renew the local TLS certificate with the existing identity key using the trusted provisioning time (§8.2); do not report success unless it is usable. `label` is optional: the Local Name for the scan response (plain ASCII, 1–20 chars, neutral, discovery contract §5.2); without it the current label stays (factory default `Lending Station`). |
| `{"cmd":"factoryReset","confirm":"ERASE"}` | setup mode | wipes keys, certificate, config, event log; `{"ok":true}` |

---

## 11. App behaviour

The smartphone is required to be online for normal use. Do not implement a normal offline mobile mode, ticket prefetch, background ticket renewal, or offline-ticket UX. This does not eliminate durable recovery: Internet or BLE connections may fail after the terminal has committed a physical action.

### 11.1 Check-in flow

1. Create `op`, save pending operation (`state = CREATED`). Check that the app can reach the backend before starting a new check-in.
2. Request a ticket on demand via `POST /bookings/{id}/tickets` → retain ticket for this attempt, terminal public key, terminal update. If the request fails, do not initiate the physical action. Do not use a prefetched ticket. On retry, preserve the operation ID and recover an unknown result before starting another action (§11.3).
3. Connection sequence (§7.2): open L2CAP CoC, establish TLS, verify the terminal's key, then confirm `tid`, `rid` and BLE protocol version.
4. `UPDATE` with the signed backend update → apply permitted clock/ack changes; no receipt disclosure. If the clock remains untrusted, follow §10.6.
5. `AUTH_REQ` → `CHALLENGE` → construct the proof with the device's permanent signing key and configured `cb` value (§4, §8.3). Set `state = PROOF_SENT` durably **before** sending `PROOF`.
6. `RESULT` → verify receipt (§9.6) → persist it to outbox and mark `state = DONE` → show local success → upload immediately (§11.4). Keep synchronization status separate from local action success.
7. After a valid RESULT, run authenticated SYNC and relay signed acknowledgements through UPDATE (§11.4). A sync error does not invalidate the result. Close when done or session time expires.
8. If STORAGE_FULL is returned after proof, keep the session open and run the same SYNC/UPDATE loop. This attempt did not commit; retain `op` and mark it retryable if no earlier unknown attempt exists. Once space has been freed, close and reconnect with the same `op`, a fresh device proof using the configured binding mode and a valid ticket (fetch a new ticket if needed). No additional grant is required. If upload/ack fails or the session times out, preserve the pending operation, retry under the same normal authorization when feasible, or escalate to admin review; do not bypass capacity. Other ERROR → §9.7; definitive rejection of this attempt → `state = FAILED` only if no earlier unresolved attempt exists. Otherwise follow §11.3.

The ticket is acquired when the user initiates check-in. If it expires before an uncommitted action, request a new ticket with the same `op`. An unavailable backend or network prevents a new check-in; do not silently fall back to offline authorization. Ticket duration remains the current D-S2 value pending a separate decision. A ticket need not be stored for normal offline use.

### 11.2 Check-out flow

Check-out still needs no ticket (D-S1). The app is online as a normal operating requirement. Use the terminal public key retained for the booking, the latest available signed terminal update, and the same permanent device key that checked in. Perform the same TLS authentication, encrypted protocol identification, pre-proof UPDATE, challenge-response, persistence, immediate receipt upload and post-proof SYNC as for check-in. `AUTH_REQ` carries `bid` instead of a ticket. The terminal authorizes check-out from its local loan state and device proof; no additional backend permission or checkout ticket is introduced. Handle post-proof STORAGE_FULL with the same SYNC/UPDATE and same-op retry as §11.1. The terminal does not require Internet access to release or close an active loan.

### 11.3 Unknown results

`state = PROOF_SENT` without a verified receipt or a definitive rejection of that operation (lost BLE or TLS connection, timeout, `STORAGE_ERROR`) is **unknown**. The app MUST:
- keep `op` and the original action/booking metadata;
- show "Result unknown – tap to retry at the locker";
- consult the backend for existing booking/receipt information where available and run `QUERY` with the same `op` on a new authenticated TLS connection when needed;
- verify and upload the recovered original receipt; after successful QUERY, run authorized SYNC/UPDATE as in §11.4; never create a duplicate event or sign the original challenge for a new TLS session.

The original contract treats `NOT_FOUND` as proof that no action happened. That is only safe when the relevant operation is still within guaranteed retained history. Because acknowledged operations may be pruned (§3.4, §10.5), absence alone is not a definitive rejection after pruning. Reconcile with backend records; if the result remains ambiguous, keep it unresolved and surface it for review. The app MUST NOT create a new `op` to get around an unknown result. The exact retention/reconciliation acceptance rule needs team confirmation; this clarification does not introduce a new wire message or REST endpoint.

### 11.4 Synchronization

| Trigger | Action |
|---|---|
| Verified RESULT | persist own signed receipt, upload immediately via HTTPS |
| Authorized SYNC_RESULT | verify and persist signed courier receipts, upload immediately via the same endpoint |
| App start (logged in), after every BLE session, pull-to-refresh on bookings | drain remaining outbox |
| Temporary network/backend/upload failure | retain outbox; retry with backoff when backend connectivity returns |

- Use the existing `POST /terminal-receipts` (§12.3) for both own-operation and courier receipts, in batches of ≤ 20. Verify signatures and terminal/resource IDs before forwarding; foreign receipt contents MUST NOT be displayed in the UI or logged. The backend MUST verify signatures, deduplicate and apply its existing booking checks independently. No encrypted upload endpoint is introduced.
- Persist before upload. Remove accepted/duplicate entries only after receiving the HTTPS result. Permanently rejected entries are not retried automatically; keep only minimal bounded diagnostic metadata and report for admin review. A rejected entry or acknowledgement gap may block queue progress; never skip a gap or fabricate an ack.
- Save the latest backend-signed update per `tid`; prefer the highest `iat`, and on equal timestamps the highest `ack`. Deliver via UPDATE immediately if the BLE session is still open; otherwise at the next connection, before AUTH_REQ. HTTPS upload alone does not free terminal space. Use the signed ack and UPDATE_RESULT to determine progress; if not confirmed, retain the update and resume later.
- Drain in order: SYNC → verify and persist oldest batch → HTTPS upload → UPDATE with returned signed ack → next SYNC. If a nonempty batch is returned, the applied acknowledgement must cover at least its oldest event; otherwise stop and report the gap rather than looping. Stop safely on errors, empty queue or approaching session timeout. Local action success and synchronization status are separate. The terminal does not wait for HTTPS inside its atomic event transaction.
- A full queue can be drained using a valid CHECK_IN or CHECK_OUT proof even if the new event is refused with STORAGE_FULL. A successful QUERY or retry of a saved operation also permits SYNC. No independent sync-only credential, booking-free access or new endpoint exists. If no eligible device can authenticate (e.g. no valid booking, loan or recoverable operation), the queue remains pending until an eligible device arrives or an authorized maintenance process is arranged. Do not erase pending events or relax proof requirements to recover space. This is an accepted availability trade-off of removing the sync grant.
- Background receipt-upload retry may be used, but no background ticket preparation or supported offline-phone flow is required.

### 11.5 Local storage

| Data | Store | Deleted when |
|---|---|---|
| Device key | Keystore / Secure Enclave | app uninstall (subject to platform lifecycle; §5) |
| `deviceId`, `dkid` | app storage | revoked |
| Pending operations (`op`, `bid`, `act`, `tid`, `state`, `createdAt`) | app database | `DONE`/`FAILED` and older than 7 days; unresolved operations are retained |
| Receipt outbox (signed own and courier receipts) | app-private database, no UI access to foreign receipts | after accepted/duplicate upload or permanent rejection handling (§11.4) |
| Terminal cache (`tid`, `rid`, public key) | app database | booking completed or cancelled and no pending recovery needs it |
| Terminal updates (per `tid`) | app database | replaced by a newer one |
| On-demand check-in ticket | current operation memory, protected from logging | success, expiry or abandonment; a retry may request a fresh ticket |
| TLS session state and channel binding | TLS context / RAM | disconnect; never persisted |

---

## 12. Backend REST API

All endpoints require a JWT unless stated otherwise. Errors use Problem Details with `code` (as in `booking-api.md`). Objects of other users → `404`. Existing endpoints and payloads remain unchanged by BLE v4. TLS protects the BLE link; HTTPS continues to protect app/backend traffic.

### 12.1 Devices

**`POST /devices`** – register the caller's device key

Request:
```json
{ "name": "Pixel 8", "publicKey": "<b64u 65 B>" }
```
`name`: 1–64 chars. `publicKey`: valid P-256 point.

Response `201` (new) or `200` (same key already registered by the caller, idempotent):
```json
{ "id": 12, "keyId": "<dkid>", "name": "Pixel 8", "createdAt": "2026-11-26T13:00:00Z", "revokedAt": null }
```
If the caller then has more than 3 active devices, the oldest active one is revoked.

| Status / code | When |
|---|---|
| `400 VALIDATION_ERROR` | bad name or key |
| `409 DEVICE_EXISTS` | the key belongs to another user |

**`GET /devices`** → `200 [ { id, keyId, name, createdAt, revokedAt } ]` (own devices, newest first).

**`DELETE /devices/{id}`** → `204`. Sets `revokedAt` (idempotent). Foreign or unknown → `404`.

### 12.2 Tickets

**`POST /bookings/{id}/tickets`**

Request: `{ "deviceId": 12 }`

Response `200`:
```json
{
  "ticket": "<JWS bk-ticket+jwt>",
  "expiresAt": "2026-11-26T13:05:00Z",
  "terminal": { "id": 7, "resourceId": 3, "publicKey": "<b64u 65 B>" },
  "terminalUpdate": "<JWS bk-update+jwt>"
}
```

The returned terminal public key is also the trust pin for the terminal TLS certificate (§8.2). The certificate itself is provided by the terminal during TLS, not by a new backend endpoint. Ticket requests are on demand.

Checks in this order:

| # | Check | Status / code |
|---|---|---|
| 1 | Account `ACTIVE` | `403 FORBIDDEN` |
| 2 | Booking exists and belongs to the caller (also for admins) | `404 NOT_FOUND` |
| 3 | Device exists, belongs to the caller, not revoked | `409 DEVICE_REVOKED` |
| 4 | Booking status `BOOKED` | `409 BOOKING_NOT_ACTIVE` |
| 5 | `start − 10 min ≤ now ≤ end − 10 min` | `409 OUTSIDE_CHECKIN_WINDOW` |
| 6 | Resource has an `ACTIVE` terminal | `409 NO_TERMINAL` |

### 12.3 Receipts

**`POST /terminal-receipts`** – any authenticated user may upload any receipt (courier principle). Rate limit: 30 requests/min per user; more → `429 TOO_MANY_REQUESTS`.

Request: `{ "receipts": [ <receipt as §9.6>, … ] }` (1–20)

Response `200`:
```json
{
  "results": [
    { "tid": 7, "en": 42, "status": "ACCEPTED" },
    { "tid": 7, "en": 40, "status": "DUPLICATE" },
    { "tid": 9, "en": 3, "status": "REJECTED", "reason": "INVALID_SIGNATURE" }
  ],
  "terminalUpdates": [ "<JWS for tid 7>" ]
}
```
`terminalUpdates`: one fresh update per terminal that had at least one `ACCEPTED`/`DUPLICATE` receipt.

| `status` | `reason` |
|---|---|
| `ACCEPTED` | – (may be stored with conflict flag, §13.2) |
| `DUPLICATE` | – |
| `REJECTED` | `UNKNOWN_TERMINAL`, `TERMINAL_REMOVED`, `INVALID_SIGNATURE`, `INVALID_RECEIPT` (format, `rid` ≠ terminal resource), `EVENT_CONFLICT` (same `tid`+`en`, different content) |

### 12.4 Terminals (admin)

| Call | Request | Response |
|---|---|---|
| `POST /admin/terminals` | `{ "resourceId": 3, "publicKey": "<b64u>" }` | `201` provisioning bundle (§15.1) |
| `GET /admin/terminals` | – | `200 [ { id, resourceId, resourceName, status, publicKeyFingerprint, lastEventNumber, lastReceiptAt, createdAt } ]` |
| `PATCH /admin/terminals/{id}` | `{ "status": "ACTIVE" \| "INACTIVE" \| "REMOVED" }` | `200` terminal. `REMOVED` is final. |
| `GET /admin/receipt-conflicts` | `?status=OPEN` | `200 [ { receiptId, tid, en, act, bid, reason, receivedAt } ]` |
| `POST /admin/receipt-conflicts/{id}/resolve` | `{ "note": "…" }` | `200` |

| Status / code | When |
|---|---|
| `409 TERMINAL_EXISTS` | resource already has an `ACTIVE`/`INACTIVE` terminal |
| `400 VALIDATION_ERROR` | invalid key or status transition |

### 12.5 New `ErrorCode` values

`DEVICE_EXISTS`, `DEVICE_REVOKED`, `BOOKING_NOT_ACTIVE`, `OUTSIDE_CHECKIN_WINDOW`, `NO_TERMINAL`, `TERMINAL_EXISTS` (all `409`), `TOO_MANY_REQUESTS` (`429`, receipt upload rate limit).

---

## 13. Backend processing and booking lifecycle

### 13.1 Receipt processing (per receipt, in its own transaction)

1. Terminal `tid` exists → else `REJECTED UNKNOWN_TERMINAL`. Status `REMOVED` → `REJECTED TERMINAL_REMOVED`.
2. Signature valid with the terminal key, format valid, `rid` = terminal resource → else `REJECTED`. Audit `SECURITY`.
3. `(tid, en)` exists: identical → `DUPLICATE`; different → `REJECTED EVENT_CONFLICT`, audit `SECURITY`.
4. Store the receipt (raw JSON + fields), then apply it to the booking (§13.2). Booking problems do **not** reject the receipt; they set `conflict_reason` on it.
5. `ack` for the terminal update = highest `en` with all lower numbers stored.

### 13.2 Booking status transitions

```
BOOKED ──CHECK_IN receipt──▶ CHECKED_IN ──CHECK_OUT / AUTO_END receipt──▶ COMPLETED
  │                              └──── job: end + 24 h, no end receipt ───▶ COMPLETED (MISSING_CHECKOUT)
  ├── user/admin cancel before start − 10 min ─▶ CANCELLED
  └── job: end passed, no check-in ───▶ NO_SHOW
```

| Receipt | Booking state | Result | Conflict reason |
|---|---|---|---|
| CHECK_IN | `BOOKED` | `CHECKED_IN`, `actual_start = ts` | – |
| CHECK_IN | `NO_SHOW` | `CHECKED_IN`, `actual_start = ts` | `LATE_SYNC` |
| CHECK_IN | `CANCELLED` | unchanged | `BOOKING_CANCELLED` |
| CHECK_IN | `CHECKED_IN`/`COMPLETED` | unchanged | `ALREADY_STARTED` |
| CHECK_OUT | `CHECKED_IN` | `COMPLETED`, `actual_end = ts`, `end_reason = CHECK_OUT` | – |
| AUTO_END | `CHECKED_IN` | `COMPLETED`, `actual_end = ts`, `end_reason = AUTO_END` | `AUTO_END` (always, for admin review) |
| CHECK_OUT / AUTO_END | `BOOKED`/`NO_SHOW` (check-in receipt still missing) | stored, applied when the CHECK_IN arrives | `OUT_OF_ORDER` until then |
| CHECK_OUT / AUTO_END | `COMPLETED` (`MISSING_CHECKOUT`) | unchanged | `LATE_CHECKOUT` |
| CHECK_OUT / AUTO_END | `COMPLETED` (ended by an earlier receipt) | unchanged | `ALREADY_ENDED` |
| CHECK_OUT / AUTO_END | `CANCELLED` | unchanged | `BOOKING_CANCELLED` |
| any | `dkid` not a device of the booking owner | unchanged | `WRONG_DEVICE` |
| any | `tq = U` | applied | `UNTRUSTED_TIME` |

Every conflict reason appears in `GET /admin/receipt-conflicts`.

### 13.3 Scheduled jobs (every 5 min)

- `BOOKED` and `now > end` → `NO_SHOW`.
- `CHECKED_IN` and `now > end + 24 h` → `COMPLETED`, `actual_end = end`, `end_reason = MISSING_CHECKOUT`.

**AUTO_END and MISSING_CHECKOUT (0.10).** The terminal creates the AUTO_END at end + 15 min (§10.4), but the receipt only reaches the backend when a phone synchronizes with that terminal. If it arrives within 24 h after the booking end, the booking becomes `COMPLETED` with `end_reason = AUTO_END` and `actual_end = ts`; billing uses the actual times (§13.4). If the job has already set `MISSING_CHECKOUT`, the booking and its invoice stay unchanged, and the receipt is stored with the conflict reason `LATE_CHECKOUT` for admin review (§13.2); a correction of the invoice is a manual admin decision. The receipt schema, the acknowledgement and the job are unchanged.

### 13.4 Event for billing

On every transition to `COMPLETED` or `NO_SHOW` the booking module publishes:
```
BookingFinished(bookingId, status, actualStart, actualEnd, endReason)
```
Pricing rules (rounding, no-show fee, overtime) belong to the billing contract (§19 D-S10). The receipts only deliver the times.

### 13.5 Audit log

| Action | Outcome | Details (never tickets, keys or signatures) |
|---|---|---|
| `DEVICE_REGISTERED`, `DEVICE_REVOKED` | SUCCESS | deviceId, keyId |
| `TICKET_ISSUED` | SUCCESS | bookingId, deviceId, jti, exp |
| `TICKET_DENIED` | FAILURE | bookingId, code |
| `RECEIPT_ACCEPTED` | SUCCESS | tid, en, act, bookingId |
| `RECEIPT_REJECTED` | SECURITY | tid, en, reason |
| `RECEIPT_CONFLICT` | WARNING | tid, en, reason |
| `TERMINAL_REGISTERED`, `TERMINAL_STATUS_CHANGED` | SUCCESS | tid, resourceId, status |

### 13.6 Database changes (migration numbers chosen by the backend)

| Table | Change |
|---|---|
| `device` | add `key_id VARCHAR(22) UNIQUE NOT NULL`; `public_key` stays (87 chars) |
| `terminal` | `status` values `ACTIVE`/`INACTIVE`/`REMOVED`; drop `UNIQUE(resource_id)`, add partial unique index on `resource_id` where `status <> 'REMOVED'`; add `created_at` |
| `receipt` | drop `ticket_id`; add `ticket_jti UUID NULL`, `event_number BIGINT NOT NULL`, `operation_id UUID NULL`, `device_key_id VARCHAR(22) NOT NULL`, `time_quality CHAR(1) NOT NULL`, `raw JSONB NOT NULL`, `conflict_reason VARCHAR(30) NULL`, `conflict_resolved_at TIMESTAMPTZ NULL`; `signature VARCHAR(86)`; `type` values `CHECK_IN`/`CHECK_OUT`/`AUTO_END`; `UNIQUE(terminal_id, event_number)` |
| `booking` | add `actual_start TIMESTAMPTZ NULL`, `actual_end TIMESTAMPTZ NULL`, `end_reason VARCHAR(20) NULL`; status values add `NO_SHOW` |

No additional backend schema change is required for BLE v4. TLS certificates and session state are not stored by the backend; existing registered terminal public keys remain the trust source.

---

## 14. Web pages

| Page | Who | Content | API |
|---|---|---|---|
| Account → **My devices** | all users | list (name, registered, revoked); "Block" button with confirm dialog | `GET/DELETE /devices` |
| Admin → **Terminals** | ADMIN | list with status, resource, last event, last sync; "Register terminal" form (resource + public key) → shows the provisioning bundle once with a copy button; status change (deactivate, remove with warning) | §12.4 |
| Admin → **Receipt conflicts** | ADMIN | open conflicts with booking link and reason; "Mark resolved" with note | §12.4 |
| Booking detail | owner | shows `actual_start`, `actual_end`, `end_reason` when present | existing booking API, new fields |

---

## 15. Administration procedures

### 15.1 Register and provision a terminal

1. Flash firmware, set the setup jumper (setup pin to GND, see §10.9) or hold the setup button, connect USB.
2. `{"cmd":"keygen"}` → copy `publicKey`.
3. Web: Admin → Terminals → Register (resource + public key) → copy the provisioning bundle:
   ```json
   { "terminalId": 7, "resourceId": 3,
     "backendKeys": [ { "kid": "tk-2026-11", "publicKey": "<b64u>" } ],
     "time": 1795698000 }
   ```
4. `{"cmd":"provision","bundle":{…},"label":"Box 01"}` → `{"ok":true}`. The terminal creates its TLS certificate from its existing identity key and the trusted provisioning time (§8.2). The provisioning bundle and backend registration payload do not change. Remove the jumper (or release the button) and restart. LED alive blink.
5. Confirm the CoC listener is published, the app can authenticate the terminal over TLS using the registered public key and the protected `HELLO_ACK` contains the expected `tid`/`rid`. No Internet connection is configured on the terminal.

For an already provisioned terminal, update firmware and create the certificate in setup mode with the same identity key and `tid`; preserve loan state, unacknowledged receipts and event numbers. Replacing the key requires the existing replacement procedure, not silent pin changes. Renew a certificate before expiry in setup mode without changing the identity key. Certificate provisioning details are proposed in §8.2 and must be tested.

### 15.2 Take a terminal out of service (FR-05.06)

- **Maintenance:** set `INACTIVE` → no new tickets; receipts are still accepted.
- **Lost or compromised:** set `REMOVED` → no tickets, its receipts are rejected from now on. A replacement is registered as a new terminal for the same resource.
- A TLS certificate proves key possession, not current administrative status. The offline terminal cannot learn revocations instantly; normal check-in requires a fresh backend-issued ticket and the existing expiry bound applies. A previously cached terminal pin alone does not constitute new booking authorization.

### 15.3 Rotate the backend ticket key

1. Create the next key and set `BLE_TICKET_NEXT_*`.
2. The provisioning bundle now contains both keys. Re-provision every terminal (factory reset is **not** needed: `provision` with a new bundle is allowed in setup mode if `tid` is unchanged).
3. Swap: next → current. Remove the old key after all terminals are updated.

This rotation concerns the backend ticket/update signing key. The terminal's TLS/receipt identity key remains separate.

### 15.4 Factory reset

Only after `status` shows `unacked: 0` (all receipts uploaded). Then `factoryReset`, set the old terminal to `REMOVED`, register again (§15.1).

---

## 16. Versioning

- BLE protocol v4: `v = 4` in encrypted HELLO/HELLO_ACK, L2CAP CoC, permitted TLS profiles (§8) and `BLEBK4` device proof domain. Terminal status reports `proto: 4`. This is a distinct wire version because UPDATE/SYNC ordering and authorization/error handling differ from earlier drafts. Revision 0.9 retains v4 because v4 is still an unreleased draft; it adds an explicitly configured proof compatibility mode while retaining the existing JSON layout. A strict 0.8 peer can interoperate only when the 0.9 peer uses TLS 1.3 with `EXPORTER_BOUND`; do not assume other combinations interoperate.
- Revision 0.10 changes only terminal behaviour (time-triggered AUTO_END, door-open warning, §10.4) and keeps BLE wire version v4, receipt schema v1, all message formats and REST endpoints. Peers implementing 0.9 and 0.10 interoperate; an 0.9 terminal simply ends overdue loans only at the next check-in.
- Receipt schema v1: `v = 1` and the existing `BLEBK1|RCPT|…` signing string. The backend-signed ticket/update schemas, existing REST endpoints and receipt payloads remain unchanged.
- Adding optional JSON fields is compatible (receivers ignore unknown fields) and does not change the applicable version. Incompatible changes to BLE formats, transport or proof semantics require a new BLE protocol version. Signed receipt and backend object versions are independent.
- No v1/v2/v3 BLE fallback, plaintext mode or application-triggered downgrade. Standard TLS version negotiation within the explicitly permitted versions (§8.1) is allowed; proof modes are not negotiated. Deploy matching v4 app and terminal implementations. Preserve existing signed receipts and durable terminal records during migration; keep prior drafts in history. The 0.7 sync-grant/JWE proposal is superseded and MUST NOT be implemented as part of this contract.

---

## 17. Shared test vectors and reference tool (S2)

The existing `docs/api/ble-test-vectors.json` and `tools/ble-ref/` correspond to BLE v1. They have not been updated by this documentation revision. Keep the compatible ticket, update, device-key and receipt fixtures; replace the proprietary handshake/encryption fixtures with TLS-based interoperability and proof-binding tests. Do not treat old custom cryptographic vectors as evidence that BLE v4 over TLS works.

| Section | Required v4 content / coverage |
|---|---|
| `keys` | fixed test-only backend (`kid tk-test`), terminal and device P-256 keys; a terminal TLS certificate using its registered public key |
| `ticket` | unchanged claims, JWS string and verification vectors |
| `tls` | Selected TLS 1.3 and/or restricted TLS 1.2 negotiation, cipher suite, EMS for TLS 1.2, correct and incorrect key pins, certificate validity, server proof of key possession, rejection of forbidden versions/suites, early data and resumption; RFC 9266 exporter equality and fresh-session difference when enabled |
| `records` | RFC 7464 JSON sequences, arbitrary split/coalesced stream reads, limits, malformed records and incomplete input |
| `proof` | fixed test exporter `cb` or literal `-` for no-exporter mode, challenge, `BLEBK4` PROOF string and valid device signature; reject wrong challenge, operation, terminal, action, ticket, recorded proof from another connection and mismatched binding modes; test wrong exporter value when enabled |
| `receipt` | unchanged v1 receipt JSON, `RCPT` string and valid signature |
| `update` | unchanged claims and JWS |
| `sync` | pre-proof UPDATE with valid signature, unauthorized SYNC rejection, post-proof RESULT/STORAGE_FULL permits SYNC; signed plain receipt batches; acknowledgement gaps, lost ack, invalid ack beyond committed events, duplicates, capacity limits and retry with same op |
| `negative` | invalid public key point, wrong `alg`, padded b64u, TLS record tampering, invalid certificate pin, version mismatch, copied ticket, repeated proof |

ECDSA signatures are random, so vectors contain signatures to **verify**, not to reproduce. Do not require exact TLS ciphertext across fresh handshakes. For a reproducible application-proof fixture, an explicitly fixed test channel-binding value is permitted; live exporter-bound sessions MUST derive it with the TLS exporter. The no-exporter fixture uses the literal `-`.

**`tools/ble-ref/`** (existing Python 3 reference tool): preserve ticket/update generation and receipt verification. Its BLE transport must be adapted to a platform with LE CoC support plus a TLS library accepting a stream adapter and, for exporter-bound mode, exporting channel binding material. The old `bleak` GATT transport alone is not sufficient. The implementation may use a separate native test transport where required.

| Command | Purpose |
|---|---|
| `mint-ticket`, `mint-update` | create tickets/updates with the test backend key (for terminal development) |
| `checkin`, `checkout`, `query` | act as the app against a real TLS/CoC terminal |
| `fake-terminal` | act as the TLS terminal (peripheral) for app development, where the OS allows |
| `attack replay`, `attack reuse-ticket`, `attack wrong-device`, `attack wrong-terminal`, `attack clock-rollback`, `attack tamper` | ER-13 demonstrations (S5) against the revised transport |

### 17.1 Transport feasibility and acceptance gate

Before accepting the v4 implementation, demonstrate on the chosen Android device, iOS target and Arduino Nano ESP32 / ESP32-S3 firmware SDK:

- LE CoC establishment without pairing, PSM discovery, bidirectional stream delivery and disconnect handling;
- At least one common permitted TLS profile over that stream with the mandatory parameters, pinned terminal key and fresh full handshake; prefer TLS 1.3; for TLS 1.2 verify EMS, ECDHE/ECDSA/AES-GCM and no renegotiation/compression. Reject forbidden versions/suites, early data, resumption and automatic downgrade;
- For each selected proof mode, demonstrate independently computed exporter equality and fresh-session difference when enabled, or literal `-` plus fresh single-use session-local challenges when disabled. Test invalid exporter output, mismatched modes and no automatic fallback as applicable; record any unavailable feature and the explicitly approved deployment configuration;
- successful check-in, check-out without a ticket, QUERY after a dropped connection, receipt upload and a later signed acknowledgement, with the terminal disconnected from Wi-Fi/Internet;
- unchanged backend ticket/update and v1 receipt verification; no duplicate event or latch command on retries;
- pre-proof UPDATE returns no receipts; invalid proof or pre-proof SYNC returns no receipts and closes; post-proof STORAGE_FULL leaves the session open, does not commit, consume the ticket or actuate the latch, allows signed receipt batches and verified acknowledgement, then permits a same-op retry on a new authenticated session; QUERY and known-operation retries work at full capacity; hard capacity is never exceeded;
- test the accepted privacy limitation with two synthetic users: a valid courier can read the other user's pending identifiers and timestamps, but the ordinary UI and logs do not expose them, and an unauthenticated device cannot obtain them; backend rejects tampered receipts and retains owner/role checks;
- rejection of invalid pins, invalid signatures, replayed proof from another session, expired tickets, malformed records, and plaintext messages;
- bounded heap/stack, handshake time, read/write backpressure and recovery on constrained hardware, with the session timeouts in §10.1.

Record actual OS/SDK/library versions, test results and unresolved platform limitations. The Android native signing provider is separate from TLS; iOS key-provider integration, where incomplete, remains an implementation dependency. This document specifies the target design, not completed tests or verified end-to-end integration.

---

## 18. Implementation map

Each row is a task candidate. Acceptance = the referenced sections behave as specified, with tests. Existing IDs are retained; descriptions affected by the transport revision are updated.

| ID | Component | Task | Sections |
|---|---|---|---|
| S1 | shared | Accept this revised contract | all |
| S2 | shared | Update test vectors + reference tool | §17 |
| B1 | Backend | Ticket key config, JWS signing (ticket, update) | §5, §6 |
| B2 | Backend | Device registration, list, revoke, auto-revoke oldest | §12.1 |
| B3 | Backend | Terminal admin API + provisioning bundle | §12.4, §15 |
| B4 | Backend | Ticket endpoint with all checks | §12.2 |
| B5 | Backend | Receipt ingestion, dedup, ack, conflicts | §12.3, §13.1, §13.2 |
| B6 | Backend | Scheduled jobs, `BookingFinished` event, audit entries | §13.3–§13.5 |
| B7 | Backend | Migrations | §13.6 |
| A1 | App | Device key + registration lifecycle (unchanged) | §5 |
| A2 | App | BLE connection, PSM discovery, L2CAP CoC stream adapter, RFC 7464 records | §7 |
| A3 | App | TLS client (selected allowed profile), terminal key pinning, encrypted protocol identification | §8.1–§8.2, §8.4 |
| A4 | App | On-demand ticket, check-in flow | §9, §11.1 |
| A5 | App | Check-out flow | §11.2 |
| A6 | App | Unknown results + QUERY | §11.3 |
| A7 | App | Immediate receipt upload, durable outbox, separate UPDATE and proof-gated SYNC; full-queue retry | §11.4, §11.5 |
| A8 | App | Configured proof binding mode and integration/security tests (replaces custom encryption task) | §4, §8.3, §17 |
| E1 | Terminal | Setup mode, keygen, certificate provisioning, status | §8.2, §10.9 |
| E2 | Terminal | Advertising, PSM GATT characteristic, CoC listener, RFC 7464 records | §7 |
| E3 | Terminal | TLS server, encrypted protocol identification, state machine, proof-gated SYNC and rate limit | §8, §10.1 |
| E4 | Terminal | Ticket verification, session-local challenge, proof with configured binding mode | §9.3, §9.4, §10.2 |
| E5 | Terminal | Atomic storage, loans, receipts, op log, time-triggered AUTO_END with restart recovery, post-proof capacity check | §10.3–§10.5 |
| E6 | Terminal | Clock with rollback guard + updates | §10.6 |
| E7 | Terminal | Latch, door contact with 2 s debounce, LED, buzzer, non-blocking door-open warning | §10.4, §10.7 |
| E8 | Terminal | TLS integration tests, configured binding mode and hardening (replaces custom encryption task) | §8, §10.8, §17 |
| W1 | Web | My devices page | §14 |
| W2 | Web | Admin terminals page | §14, §15 |
| W3 | Web | Admin receipt conflicts page | §14 |
| S4 | shared | End-to-end check-in/out on real hardware | all |
| S5 | shared | Attack demonstrations + test report (ER-13) | §17 |

---

## 19. Decision log

D-S1–D-S12 were accepted by the team on 26.11.2026 in the original contract. D-S14 and D-S15 were accepted on 02.12.2026. The 0.6–0.10 revisions record D-S13/D-S16/D-S17/D-S18/D-S19/D-S20 and the revision of D-S7 and mark affected prior decisions explicitly; new detailed implementation choices are proposals until team review and feasibility testing. It does not claim that the entire team has already accepted the revision.

| ID | Decision | Status |
|---|---|---|
| D-S1 | Check-out needs no ticket: the terminal authorizes it from its own loan state and a proof with the same device key that checked in. *Rejected:* a separate check-out ticket (T-003 draft). Terminal-local authorization is unchanged; mobile offline operation is no longer a supported normal flow. | accepted; scope clarified by D-S13 |
| D-S2 | Ticket lifetime: until the end of the check-in window, at most 30 min (`exp = min(iat + 1800, end − 10 min)`); clock skew ±30 s. Original rationale was offline mobile ticket prefetch. Keep the lifetime pending a separate decision; remove prefetch/refresh in favour of on-demand issuance. Offline revocation delay for new check-ins remains ≤ 1830 s. | lifetime retained; prefetch superseded by D-S13 |
| D-S3 | Check-in window: `start − 10 min` to `end − 10 min`. Late arrivals can still check in. | accepted |
| D-S4 | JSON messages, max 2048 bytes. In BLE v4 the limit applies to the UTF-8 JSON body, with RFC 7464 delimiters over TLS. | retained; transport profile revised by D-S16 |
| D-S5 | No biometric requirement on the device key in v1 (login protects the app). Same device signing-key policy in BLE v4. | accepted |
| D-S6 | No denylist on the terminal: blocked devices get no new tickets; offline revocation delay ≤ 1830 s. A blocked device can still check out while its loan is active (it only returns the item). | accepted |
| D-S7 | *Original:* overdue loans (end + 15 min) end automatically with `AUTO_END` at the next valid check-in with the door closed. *Revised in 0.10:* overdue loans end automatically as soon as the trusted terminal time passes end + 15 min and the door is stably closed, independent of another booking; with an open door the terminal warns periodically and ends the loan when the door is closed (§10.4). The backend still completes loans without an end receipt after end + 24 h as `MISSING_CHECKOUT`. | revised 13.12.2026 (T-119); team review pending |
| D-S20 | 0.10: time-triggered AUTO_END with exactly-once commit (one atomic write that removes the loan), latch only after the write, recovery from the persisted loan record at boot, non-blocking door-open warning, `AUTO_END_PENDING` without latch change when the commit fails, no AUTO_END with an untrusted clock, and refusal of new check-ins while a loan or warning is unresolved. No new message, receipt field or REST endpoint. | proposed (T-119); team review and firmware validation pending |
| D-S8 | One active terminal per resource; a replacement is allowed after `REMOVED`. | accepted |
| D-S9 | Original BLE channel encryption: ephemeral ECDH P-256, HKDF-SHA256, AES-128-GCM, custom handshake and message counters, development-only plaintext mode. *Original rationale:* signatures alone protect integrity but not confidentiality. The confidentiality requirement remains; the custom construction and plaintext mode are replaced by authenticated TLS (D-S16, D-S19). | superseded by D-S16 |
| D-S10 | Pricing for no-show, overtime and missing check-out is **not part of this contract** (security only). This contract only delivers `actualStart`, `actualEnd` and `endReason` (§13.4). The billing rules are documented in [billing.md](billing.md). | out of scope |
| D-S11 | Max 3 active devices; registering a 4th revokes the oldest. | accepted |
| D-S12 | Android first, iOS with the same protocol afterwards. | accepted |
| D-S13 | Terminal offline; smartphone online in normal operation. Obtain check-in tickets on demand; remove prefetch, background ticket renewal and offline-mobile UX. Upload receipts immediately, preserving durable error recovery and signed acknowledgement through the phone. | requested revision; team review pending |
| D-S14 | Discovery follows `docs/ble-advertising-and-discovery.md` (T-070): service UUID `fd698d10-c5c7-429b-9fb3-18a41dd73998`, no terminal ID in advertising, neutral Local Name. The old signed `HELLO_ACK` identification is replaced by TLS key authentication followed by encrypted `HELLO_ACK` with IDs. GATT is retained only for PSM discovery. | accepted 02.12.2026; identification/transport revised by D-S16 |
| D-S15 | Prototype terminal: setup mode by a jumper from the setup pin to GND (planned D4, fixed in the wiring documentation; no button in the box); **no flash or NVS encryption** (board SDK does not enable it, eFuse changes are irreversible). Documented as a known limit with mitigations in §10.8; required for production. | accepted 02.12.2026 |
| D-S16 | Adopt L2CAP CoC and standard TLS instead of manual GATT fragmentation and proprietary secure channel. The 0.6–0.8 drafts required TLS 1.3 and exporter binding. Keep the permanent signing keys, tickets, challenge-response and signed receipts. Authenticate the terminal with its registered public key and forbid plaintext. | retained; TLS version and binding policy revised by D-S19 |
| D-S17 | Separate UPDATE and SYNC; original 0.7 proposal also included a sync grant and JWE receipt encryption with new backend endpoints and recipient key. | partially retained; grant/JWE/extra endpoints superseded by D-S18 |
| D-S18 | 0.8: retain signed UPDATE before/after proof; permit SYNC only after a valid device proof leading to RESULT or STORAGE_FULL. Check queue capacity after proof and idempotency lookup; STORAGE_FULL does not close the authenticated session. Use existing signed receipt objects and existing REST upload/ack. Remove sync grant, JWE and additional provisioning keys/endpoints. Explicitly accept the risk that authenticated couriers can read other users' pending receipt identifiers and timestamps; record privacy limitation (§1) and production follow-up. | requested/accepted by requester for prototype; formal team review and hardware validation pending |
| D-S19 | 0.9: prefer TLS 1.3; permit the restricted TLS 1.2 compatibility profile and explicitly configured no-exporter proof mode for the prototype where needed. Keep mandatory authenticated TLS, pinned terminal key, fresh device challenge and all D-S18 synchronization/privacy decisions. No automatic security fallback; demonstrate the selected common profile before acceptance. Clarify historical BLE versions; current unreleased BLE wire version remains v4 and receipt format remains v1. | requested revision; formal team review and platform validation pending |

**Implementation details proposed for review (not additional accepted team decisions):** the new PSM characteristic UUID and its encoding (§7.1); RFC 7464 message delimitation and body-size interpretation (§7.3); TLS interoperability profiles, certificate pinning using the existing identity key, certificate validity/renewal, encrypted protocol identification and configured RFC 9266 exporter/no-exporter proof mode (§8); separate BLE v4 and receipt v1 version domains (§16); the conservative treatment of an absent operation after op-log pruning (§11.3). Validate these choices on the actual platforms. The ticket lifetime remains unchanged; a shorter duration needs a separate decision. No change to other repository files, source code, fixtures, report or existing discovery document is included in this revision. The conservative clock recovery policy (§10.6), v4 wire version, post-proof hard capacity guard and same-session acknowledgement loop must be validated; no successful TLS/CoC/exporter spike has been established; the selected common TLS profile and proof mode still require real-device validation. The lack of a booking-free synchronization path and the courier privacy limitation are explicit prototype trade-offs. The privacy limitation should also be recorded in the project report during team review.
