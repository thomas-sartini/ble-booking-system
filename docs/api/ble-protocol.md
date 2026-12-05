# BLE Access Protocol – Contract v1

Status: **Version 0.5** – decisions D-S1…D-S12 accepted on 26.11.2026 (D-S13 is reserved for the Mobile connectivity scope decision, PR #208) · 0.4 (30.11.2026): clarifications found by the reference implementation (T-109) in §3.2, §3.3, §7.3, §9.3, §9.4, §10.1, §10.6, §15.1 · 0.5 (02.12.2026): discovery aligned with `docs/ble-advertising-and-discovery.md` in §7.1, §7.2, §10.9 (D-S14); setup jumper and no flash/NVS encryption in the prototype in §1, §5, §10.5, §10.8, §10.9, §15.1 (D-S15) · Owner: Nicola · Implements T-003 (BLE Access and Security Concept)

This document is the **binding interface** between **Terminal**, **Mobile App**, **Backend** and **Web** for device registration, check-in, check-out, receipts, offline synchronization and terminal administration. Every component is built in parallel against this contract and the shared test vectors (§17). If something does not fit, change the contract first, then the code.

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
7. BLE transport (GATT, connection sequence, framing)
8. Secure channel (handshake, encryption)
9. Messages after the handshake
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
| Terminal works fully offline | Terminal verifies everything with public keys it already has; it never talks to the backend | §6, §10 |
| Fake terminals get nothing | App verifies the terminal's handshake signature before sending any data | §8 |
| Nobody in radio range can read or change messages | Ephemeral ECDH + AES-128-GCM per connection | §8 |
| A copied ticket is useless | Ticket bound to one device public key; device signs a fresh challenge | §6.1, §9.4 |
| Recorded traffic cannot be replayed | Fresh ephemeral keys and nonces, single-use challenge, single-use ticket ID, strict message counters | §8, §9 |
| Retries never cause a second action | Operation ID (`op`); same `op` returns the same receipt | §10.3 |
| Every event reaches the backend exactly once | Signed receipts with a per-terminal event number; backend acknowledges; terminal keeps unacknowledged receipts; any phone can carry them | §9.2, §13.1 |
| Clock cannot be turned back | DS3231 + persisted last seen time + backend-signed time | §10.6 |
| A forgotten check-out does not block the locker forever | Overdue loans end automatically at the next valid check-in | §10.4 |

**Attacker model.** An attacker ("Max") can listen to all BLE traffic, send, drop, delay and change BLE packets, run his own app, own a registered account and device, and set up a fake terminal. He cannot extract keys from Android Keystore / Secure Enclave, or from a production terminal with flash encryption. In the prototype the terminal flash is not encrypted (§10.8, D-S15).

**Out of scope (known limits).** Relay attacks (live forwarding between a victim's phone and the terminal, also not prevented by encryption), physical attacks on the terminal hardware (in the prototype the flash is not encrypted, so someone with physical access can read the terminal identity key, §10.8, D-S15), radio jamming, walk-in access without booking (FR-03.05, separate concept).

**No BLE pairing/bonding.** All security is at the application layer, identical on Android and iOS.

**Offline limits (NFR-01.04).** The longest offline credential is a check-in ticket: at most **1800 s** (+30 s clock skew). Blocking a device therefore takes effect at the terminal after at most **1830 s**. A blocked device can still check out while its loan is active (§19 D-S6).

---

## 2. Responsibilities

| | Terminal (ESP32-S3) | Mobile App | Backend | Web |
|---|---|---|---|---|
| Keys | Own identity key (generated on device). Backend ticket public key(s). | Device key in Keystore / Secure Enclave. Cached terminal public keys. | Ticket signing key(s). Terminal and device public keys. | none |
| Decides | Local access: ticket, proof, loan state, door, time | nothing security-relevant | Who gets a ticket; what a receipt means for booking and billing | nothing |
| Stores | Loan, event log + receipts, op log, used ticket IDs, trusted time | Pending operations, receipt outbox, terminal updates, terminal cache | Devices, terminals, receipts, bookings, audit log | nothing |
| Talks to | App (BLE), USB serial for provisioning | Backend (HTTPS), terminal (BLE) | App, Web (HTTPS) | Backend (HTTPS) |

The app is a **courier**: everything it carries between backend and terminal is signed by the sender. A modified app cannot forge anything.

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
| Public key | SEC1 uncompressed, 65 bytes `0x04‖X‖Y`, as `b64u` (87 chars) |
| Signature (outside JWS) | raw `r‖s`, 64 bytes, as `b64u` (86 chars). Platform DER output MUST be converted. |
| Times | Unix epoch **seconds**, UTC, integer |
| JSON | UTF-8, no BOM. Receivers MUST ignore unknown fields and MUST reject missing required fields or wrong types (`BAD_MESSAGE` / `400`). |

### 3.3 Validation rules (all receivers)

- Public keys MUST be validated as points on P-256 (mbedTLS `mbedtls_ecp_check_pubkey`; Java/Kotlin: check with `ECPoint` against the curve before use). Invalid → reject.
- Signatures: `r` and `s` MUST be in `[1, n−1]`. Both high-S and low-S are accepted.
- JWS: exactly 3 parts; the header MUST contain exactly the three members `alg`, `kid`, `typ` and no others; `alg` MUST be `"ES256"` (anything else, including `none`, → reject), `typ` the expected one and `kid` a known key.

### 3.4 Limits

| Limit | Value |
|---|---|
| BLE message (after reassembly, incl. encryption overhead) | 2048 bytes |
| Ticket JWS | ≤ 1024 chars |
| Terminal update JWS | ≤ 512 chars |
| Receipts per `SYNC_RESULT` | ≤ 3 |
| Receipts per upload request | 1–20 |
| Terminal receipt queue | 200 events; CHECK_IN refused at ≥ 190 |
| Terminal op log | all unacknowledged operations + the last 200 |
| Used ticket store | until `exp` + 10 min, at least 64 entries |
| Active devices per user | 3 |

---

## 4. Crypto suite and signing strings

| Purpose | Algorithm |
|---|---|
| Signatures | ECDSA P-256 with SHA-256 |
| Key agreement | ECDH P-256, ephemeral per connection |
| Key derivation | HKDF-SHA256 (RFC 5869) |
| Encryption | AES-128-GCM, 12-byte nonce, 16-byte tag |
| Hash | SHA-256 |
| Random | CSPRNG only (`SecureRandom`, `SecRandomCopyBytes`, `esp_fill_random` with radio enabled) |

Libraries: Nimbus JOSE + `java.security` (backend), Android Keystore + `java.security`/`javax.crypto` (Android), CryptoKit (iOS), mbedTLS from the ESP32 Arduino core (terminal).

### Signing strings

Every signature outside JWS is ECDSA-SHA256 over a **signing string**: UTF-8, fields joined with `|`, exact order, no spaces, integers in decimal without leading zeros, binary values as `b64u`, a missing value as `-`.

| Name | Signed by | String |
|---|---|---|
| `HS` handshake | terminal identity key | `BLEBK1\|HS\|<appEpk>\|<termEpk>\|<appNonce>\|<termNonce>\|<tid>\|<rid>` |
| `PROOF` | device key | `BLEBK1\|PROOF\|<th>\|<c>\|<op>\|<act>\|<bid>\|<tid>\|<rid>\|<jti or ->` |
| `RCPT` receipt | terminal identity key | `BLEBK1\|RCPT\|<tid>\|<rid>\|<en>\|<op or ->\|<act>\|<bid>\|<dkid>\|<jti or ->\|<ts>\|<tq>` |

`th` = `b64u(SHA-256(HS))`, `c` = challenge as sent.

---

## 5. Keys and their lifecycle

| Key | Created by | Private part | Public part goes to |
|---|---|---|---|
| Backend ticket key | admin (once, `openssl ecparam -name prime256v1 -genkey`) | Railway secret `BLE_TICKET_PRIVATE_KEY` (PKCS#8 PEM) + `BLE_TICKET_KID` | every terminal at provisioning |
| Next ticket key (rotation only) | admin | `BLE_TICKET_NEXT_PRIVATE_KEY` + `BLE_TICKET_NEXT_KID` | terminals, before switching |
| Terminal identity key | terminal, in setup mode | NVS (not encrypted in the prototype, §10.8) | backend (admin), then app with each ticket |
| Device key | app, once per installation and user | Android Keystore (StrongBox if available) / iOS Secure Enclave, non-exportable | backend (`POST /devices`), then terminal inside each ticket |
| Ephemeral session keys | app and terminal, per connection | RAM only, deleted at disconnect | peer, inside the handshake |

### Device key lifecycle (app)

- Key alias: `blebk_device_<userId>`. Purpose: sign. Algorithm: EC P-256, digest SHA-256. **No** user-authentication requirement in v1 (§19 D-S5).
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
| `exp` | epoch s | `min(iat + 1800, bend − 600)` (end of the check-in window, at most 30 min) |

Tickets are **not stored** in the backend. Every call issues a new ticket with a new `jti`; earlier unused tickets stay valid until their `exp`.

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

### 7.1 GATT

**Advertising and scanning are defined in [`docs/ble-advertising-and-discovery.md`](../ble-advertising-and-discovery.md)** (the discovery contract). That document is authoritative for everything before the GATT connection: service UUID, advertising packet, Local Name, interval, TX power, app scanning and candidate handling. This contract starts at the GATT connection. The values below repeat the discovery contract for convenience.

| Item | Value |
|---|---|
| Service UUID (BLE Booking Service, advertising and primary GATT service) | `fd698d10-c5c7-429b-9fb3-18a41dd73998` (discovery contract §4) |
| RX characteristic (app → terminal), Write **with** response | `8b0ed43e-09c3-46a3-8bb1-9ffd97e2eab8` |
| TX characteristic (terminal → app), Notify | `d576b251-4d71-41a3-8270-a62cd9d79769` |
| Advertising | as in the discovery contract §5–§6: `ADV_IND` with flags and the service UUID only, a neutral display label (Local Name, set at provisioning, §10.9) in the scan response, interval 100–250 ms, TX power −24 dBm. **No terminal ID in the advertisement.** Used only to find candidates; **never trusted**. |
| Advertising while a central is connected | stopped (one connection at a time) |

### 7.2 Connection sequence (app)

1. Scan as in the discovery contract §7: filter on the service UUID, deduplicate, drop stale candidates, sort by smoothed RSSI. Scan timeout 15 s.
2. Connect to the strongest candidate, or to the one the user picks (timeout 10 s).
3. Android: request MTU 247. iOS: use `maximumWriteValueLength(for: .withResponse)`. Chunk size = negotiated MTU − 3 (iOS: the reported value).
4. Discover the service and both characteristics. Missing → abort.
5. Enable notifications on TX (write CCCD) and wait for confirmation.
6. Send `HELLO` (§8).
7. **Select the right terminal by `HELLO_ACK`:** the advertisement carries no terminal ID, so the app identifies the terminal only here.
   - `tid`/`rid` differ from the expected terminal → disconnect without sending anything else and try the next candidate.
   - `tid`/`rid` match but the signature does not verify with the expected terminal public key → disconnect, never send the ticket, try the next candidate and log a possible fake terminal.
   - No candidate left → "Locker not found".

The terminal sends only in response to app messages. It uses `MTU − 3` as its notification chunk size.

### 7.3 Framing

A **message** is a byte array of at most 2048 bytes, split into chunks:

```
chunk = flags (1 byte) ‖ data
flags: bit0 = FIRST, bit1 = LAST, other bits 0
the FIRST chunk's data starts with the total message length (uint16, big endian)
```

The length field counts the message bytes only (not the 2 length bytes). The receiver drops the connection if:
- a chunk arrives without FIRST while no message is in progress, or with FIRST while a message is in progress;
- reserved flag bits are set;
- the announced length is > 2048, is exceeded, or a LAST chunk does not complete exactly the announced length;
- a message is incomplete 2 s after its FIRST chunk. The app writes chunks one after the other (write with response). The terminal sends notifications one after the other.

---

## 8. Secure channel

### 8.1 Handshake (plain JSON)

**`HELLO`** (app → terminal)

| Field | Type | Rule |
|---|---|---|
| `t` | `"HELLO"` | |
| `v` | int | protocol version, `1` |
| `epk` | b64u 65 B | app ephemeral public key (new per connection) |
| `n` | b64u 16 B | app nonce (random) |

**`HELLO_ACK`** (terminal → app)

| Field | Type | Rule |
|---|---|---|
| `t` | `"HELLO_ACK"` | |
| `v` | int | `1` |
| `tid`, `rid` | int | own IDs |
| `epk` | b64u 65 B | terminal ephemeral public key (new per connection) |
| `n` | b64u 16 B | terminal nonce (random) |
| `sig` | b64u 64 B | terminal identity key over `HS` |

The app MUST verify, before sending anything else, otherwise disconnect:
- `sig` is valid for the terminal public key from the backend for this booking (§12.2, cached for check-out);
- `tid` and `rid` are the expected ones.

Unsupported `v` → terminal answers plain `{"t":"ERROR","code":"UNSUPPORTED_VERSION"}` and disconnects.

### 8.2 Key derivation

```
Z    = ECDH(own ephemeral private key, peer ephemeral public key)   32-byte X coordinate
th   = SHA-256(HS)
kA2T = HKDF-SHA256(ikm = Z, salt = th, info = "BLEBK1 a2t", L = 16)
kT2A = HKDF-SHA256(ikm = Z, salt = th, info = "BLEBK1 t2a", L = 16)
```

Ephemeral private keys, `Z` and session keys MUST be deleted at disconnect.

### 8.3 Encryption

Every message after `HELLO_ACK` is
```
ciphertext‖tag = AES-128-GCM(key, nonce, plaintext = JSON, aad = empty)
nonce = 0x00000000 ‖ counter (uint64, big endian)
```
App → terminal uses `kA2T`, terminal → app uses `kT2A`. Each direction has its own counter starting at **0**, +1 per message. The receiver tracks the next expected counter; a decryption failure (wrong counter, changed bytes, replay) MUST end the connection without an answer.

### 8.4 Implementation stages

- **Stage 1:** all messages after the handshake are sent as plain JSON. Handshake, signatures, proof binding to `th` and everything else are already final. Used to build and debug.
- **Stage 2:** encryption (§8.2–§8.3) is added in the transport layer only (one encrypt/decrypt function on each side).
- **Release builds MUST always encrypt.** Plain mode exists only behind a compile-time flag in development firmware and development app builds (`BLE_PLAINTEXT_DEV`). There is no negotiation over the air (no downgrade possible).

---

## 9. Messages after the handshake

### 9.1 Sequence

```
App                                       Terminal
 │── HELLO ─────────────────────────────────▶│
 │◀──────────────────────────── HELLO_ACK ───│   app verifies terminal
 │══ SYNC ══════════════════════════════════▶│   optional, at most once, before AUTH_REQ
 │◀═══════════════════════════ SYNC_RESULT ══│
 │══ AUTH_REQ (CHECK_IN | CHECK_OUT | QUERY) ▶│
 │◀═══════════════════════════════ CHALLENGE ═│   or ERROR → end
 │══ PROOF ═════════════════════════════════▶│
 │◀═══════════════════════ RESULT or ERROR ══│   → terminal disconnects after 2 s
```

The app SHOULD always send `SYNC`, with `update` if it has one for this terminal.

### 9.2 `SYNC` / `SYNC_RESULT`

| `SYNC` field | Type | Rule |
|---|---|---|
| `t` | `"SYNC"` | |
| `update` | string, optional | terminal update JWS for this `tid` |

| `SYNC_RESULT` field | Type | Meaning |
|---|---|---|
| `t` | `"SYNC_RESULT"` | |
| `clock` | `"TRUSTED"` \| `"UNTRUSTED"` | after applying the update |
| `lastEvent` | int | highest event number so far (0 = none) |
| `ack` | int | highest acknowledged event number known to the terminal |
| `receipts` | array of receipt, 0–3 | oldest unacknowledged receipts |

An invalid or old `update` is ignored silently (no error); `SYNC_RESULT` is sent anyway.
The app uploads the received receipts like its own (§11.4). Any app carries any terminal's receipts.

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
3. Equal → `CHALLENGE`. The `PROOF` is verified with the device key saved with the operation (its `jti` field is the `jti` of the ticket sent in **this** `AUTH_REQ`, which may be a new ticket); then §10.3 step 1 returns the saved receipt and any saved `related` receipts.

This makes "retry with the same `op`" (§9.7: `TICKET_EXPIRED`, `CHALLENGE_EXPIRED`, `DOOR_OPEN`, `STORAGE_ERROR` …) return the saved receipt instead of `TICKET_USED`, `ALREADY_STARTED` or `NO_ACTIVE_LOAN`.

Checks **before** the challenge for a **new** `op` (failure → `ERROR`, end):

| act | Checks in this order |
|---|---|
| CHECK_IN | §10.2 steps 1–6 (this includes the clock check) → `jti` not used → loan state allows (§10.3) → receipt queue < 190 |
| CHECK_OUT | active loan exists and is `bid` |
| QUERY | `op` exists in the op log (else `NOT_FOUND`) |

### 9.4 `CHALLENGE` / `PROOF`

| Message | Field | Type | Rule |
|---|---|---|---|
| `CHALLENGE` | `t`, `c` | `"CHALLENGE"`, b64u 32 B | new random value, valid **10 s**, bound to this connection, deleted after one use, on disconnect and on expiry |
| `PROOF` | `t`, `op`, `sig` | `"PROOF"`, UUID, b64u 64 B | device signature over `PROOF` string (§4); `op` MUST equal the `AUTH_REQ` `op`, otherwise `BAD_MESSAGE` |

Verification key: `dpk` from the ticket (CHECK_IN); the device key saved with the loan (CHECK_OUT) or with the operation (QUERY). For QUERY, the `PROOF` string uses `act = QUERY`, `bid` of the saved operation and `jti = -`.

### 9.5 `RESULT`

| Field | Type | Meaning |
|---|---|---|
| `t` | `"RESULT"` | |
| `receipt` | receipt | the receipt of this operation (new, or the saved one) |
| `related` | array of receipt, optional | an `AUTO_END` receipt created by this check-in (§10.4) |

### 9.6 Receipt

| Field | Type | Meaning |
|---|---|---|
| `v` | int | `1` |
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

The app MUST verify `sig` with the cached terminal key and that `op`, `act`, `bid`, `tid` match its request. Only then it shows success.

### 9.7 `ERROR`

| Field | Type |
|---|---|
| `t` | `"ERROR"` |
| `code` | string, table below |

Every `ERROR` ends the connection (terminal disconnects after 2 s). `final` tells the app whether retrying the same request can succeed.

| Code | When | Final | App reaction | App text key |
|---|---|---|---|---|
| `UNSUPPORTED_VERSION` | `v` unknown | yes | stop | `ble.error.update_required` |
| `BAD_MESSAGE` | unparseable, wrong order, wrong `t`, missing field | yes | stop, log | `ble.error.generic` |
| `TICKET_INVALID` | signature, `kid`, `typ`, `act` or format wrong | yes | new ticket once, then stop | `ble.error.ticket_invalid` |
| `TICKET_NOT_YET_VALID` | `now < nbf − 30` | yes | wait, new ticket | `ble.error.too_early` |
| `TICKET_EXPIRED` | `now > exp + 30` | yes | new ticket (needs network), same `op` | `ble.error.ticket_expired` |
| `WRONG_TERMINAL` | `tid`/`rid` mismatch | yes | stop | `ble.error.wrong_locker` |
| `TICKET_USED` | `jti` already used | yes | new ticket, same `op` | `ble.error.ticket_expired` |
| `CHALLENGE_EXPIRED` | `PROOF` after 10 s | no | reconnect, same `op` | `ble.error.timeout` |
| `PROOF_INVALID` | signature wrong | yes | stop, log | `ble.error.generic` |
| `RESOURCE_IN_USE` | another loan active and not overdue | yes | stop | `ble.error.in_use` |
| `ALREADY_STARTED` | `bid` was checked in here with another `op` | yes | QUERY with the old `op` if known | `ble.error.already_checked_in` |
| `NO_ACTIVE_LOAN` | CHECK_OUT without matching loan | yes | stop | `ble.error.no_active_loan` |
| `DOOR_OPEN` | CHECK_OUT or AUTO_END with door open | no | "close the door", same `op` | `ble.error.door_open` |
| `TIME_UNTRUSTED` | clock UNTRUSTED (§10.6) | no | get a fresh update from backend, reconnect with SYNC | `ble.error.terminal_time` |
| `OP_CONFLICT` | `op` reused with other details | yes | stop, log | `ble.error.generic` |
| `NOT_FOUND` | QUERY: nothing saved for `op` | yes | action did **not** happen, may start a new `op` | – |
| `BUSY` | another state-changing action is running | no | retry after 2 s | `ble.error.busy` |
| `RATE_LIMITED` | too many failures (§10.1) | no | retry after 60 s | `ble.error.busy` |
| `STORAGE_FULL` | queue ≥ 190 | no | upload receipts (SYNC), retry | `ble.error.terminal_full` |
| `STORAGE_ERROR` | save failed | no | treat as **unknown**, QUERY same `op` | `ble.error.unknown_result` |

---

## 10. Terminal behaviour

### 10.1 Session state machine

| State | Accepts | On valid message | On timeout | On anything else |
|---|---|---|---|---|
| `ADVERTISING` | connection | → `AWAIT_HELLO` (stop advertising) | – | – |
| `AWAIT_HELLO` | `HELLO` | send `HELLO_ACK` → `READY` | 5 s → disconnect | `BAD_MESSAGE` → `CLOSING` |
| `READY` | `SYNC` (once), `AUTH_REQ` | `SYNC` → `SYNC_RESULT`, stay; `AUTH_REQ` checks ok → `CHALLENGE` → `AWAIT_PROOF`; checks fail → `ERROR` → `CLOSING` | 15 s idle → disconnect | `BAD_MESSAGE` → `CLOSING` |
| `AWAIT_PROOF` | `PROOF` | verify → `PROCESSING` | 10 s → `CHALLENGE_EXPIRED` → `CLOSING` | `BAD_MESSAGE` → `CLOSING` |
| `PROCESSING` | nothing | §10.3 → `RESULT`/`ERROR` → `CLOSING` | – | ignored |
| `CLOSING` | nothing | – | 2 s → disconnect → `ADVERTISING` | ignored |

- Whole connection max **60 s**.
- Decryption failure in any state → disconnect immediately, no answer.
- **Rate limit:** 5 `TICKET_*`/`PROOF_INVALID`/`BAD_MESSAGE` errors within 60 s → block for 60 s. During the block the terminal still accepts the connection and answers `HELLO` with `HELLO_ACK` (so the app can verify it), then answers the **first message after `HELLO_ACK`** with `RATE_LIMITED` and disconnects.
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
   - same `bid`, `act`, `dkid` → resend the **saved receipt**, no new event, no latch command;
   - otherwise → `OP_CONFLICT`.
2. Re-check the local conditions:

| act | Condition | Error |
|---|---|---|
| CHECK_IN | `jti` not used | `TICKET_USED` |
| CHECK_IN | `bid` never checked in here | `ALREADY_STARTED` |
| CHECK_IN | no active loan, **or** active loan is overdue (§10.4) and door closed | `RESOURCE_IN_USE` / `DOOR_OPEN` |
| CHECK_OUT | active loan is `bid`, proof made with its device key | `NO_ACTIVE_LOAN` |
| CHECK_OUT | door contact closed | `DOOR_OPEN` |

3. Build the receipt(s): next `en` (and `en+1` if an `AUTO_END` comes first), `ts = now`, `tq`; sign.
4. **One atomic write:** loan state + event(s) + receipt(s) + op log entry + used `jti`.
5. **Only after the write succeeded:** latch command, feedback, `RESULT`.
6. Write failed → `STORAGE_ERROR`, no latch command.

### 10.4 Loans, overdue and AUTO_END

- Loan record: `bid`, `dkid`, `dpk`, `op`, `start` (= receipt `ts`), `bend` (from ticket).
- A loan is **overdue** when the clock is TRUSTED and `now > bend + 900` (15 min grace).
- A valid CHECK_IN for **another** booking while an overdue loan is active and the door is closed:
  1. creates an `AUTO_END` event for the old loan (`op = -`, `jti = -`, old `bid`/`dkid`, `ts = now`),
  2. then the new CHECK_IN event, in the **same** atomic write, and
  3. returns the `AUTO_END` receipt in `related`.
- With an UNTRUSTED clock a loan is never overdue (→ `RESOURCE_IN_USE`).
- Booking extensions during use (FR-04.03) are not known to the terminal. This is safe because the backend never issues a ticket for an overlapping booking.

### 10.5 Storage

| Data | Where | Rule |
|---|---|---|
| Identity key, backend keys, `tid`, `rid`, label, provisioned flag | NVS (encrypted only in production, §10.8) | written only in setup mode |
| Loan, event log with receipts, op log, used `jti`s | LittleFS (on encrypted flash only in production, §10.8) | atomic: write temp file, `fsync`, rename |
| `lastSeenTime`, last update `iat`, `ack` | NVS | `lastSeenTime` every 60 s and with every event |

Events `≤ ack` are deleted from the queue but stay in the op log until it is pruned (§3.4).

### 10.6 Clock

- Source: DS3231 (UTC).
- At boot: `RTC < lastSeenTime` → **UNTRUSTED**. Otherwise TRUSTED.
- UNTRUSTED: CHECK_IN refused (`TIME_UNTRUSTED`), loans never overdue. CHECK_OUT and QUERY work; their receipts carry `tq = U`.
- Terminal update with valid signature, own `tid` and `iat ≥` last accepted `iat`:
  - apply `ack = max(ack, update.ack)`;
  - if UNTRUSTED: set the clock to `iat`, → TRUSTED;
  - if TRUSTED and `iat > now`: set the clock forward to `iat`;
  - a TRUSTED clock is **never moved backwards** by an update. Updates are usually minutes or hours old when they arrive, so they cannot correct a clock that runs fast; the DS3231 drift (±2 ppm, about 1 min per year) does not need it;
  - store `iat`.

### 10.7 Hardware behaviour and feedback

| Situation | Latch | LED | Buzzer |
|---|---|---|---|
| Idle, no loan | locked | off (green blink every 5 s = alive) | – |
| CHECK_IN success | release, stays released during the loan | green 3 s | 1 short |
| CHECK_OUT success | lock | green 3 s | 1 short |
| Any rejection | unchanged | red 2 s | 3 short |
| `DOOR_OPEN` | unchanged | yellow 3 s | 2 long |
| Clock UNTRUSTED or queue ≥ 190 | – | yellow blink every 5 s | – |
| Setup mode | locked | blue steady | – |

The door contact alone never starts or ends a loan.

### 10.8 Hardening

- **No flash encryption and no NVS encryption in the prototype** (D-S15). The SDK of the board package does not enable them, and enabling them changes eFuses irreversibly.
  - **Known limit:** someone who opens the box and connects a USB cable can read the flash, including the terminal identity key. With it they could impersonate this terminal: sign handshakes and forge receipts for its resource.
  - **Mitigations in the prototype:** the terminal sits inside the locked box; the backend rejects receipts that do not fit the booking (§13.2 conflicts) and audits rejected signatures; an admin sets a suspected terminal to `REMOVED` (§15.2), after which all its receipts are rejected, and provisions a new key.
  - **Production:** enable flash encryption and NVS encryption in release mode together with secure boot, on a board configuration that supports it.
- Never log keys, tickets, proofs, challenges, session keys or signatures. Serial output in normal mode: state changes and error codes only.

### 10.9 Provisioning over USB serial

Setup mode is selected during boot by the **setup input**: a setup button held down, or in the prototype (the box has no button) a **jumper wire from the setup pin to GND** (planned: D4; the pin is fixed in the terminal wiring documentation). Without it the terminal boots normally; the input is only read at boot. Both need physical access inside the box. Serial 115200 baud, one JSON object per line.

| Command | Allowed when | Answer |
|---|---|---|
| `{"cmd":"status"}` | always | `{"provisioned":bool,"tid":int\|null,"rid":int\|null,"label":string,"lastEvent":int,"ack":int,"unacked":int,"clock":"TRUSTED"\|"UNTRUSTED","fw":"x.y.z","proto":1}` |
| `{"cmd":"keygen"}` | setup mode, not provisioned | `{"publicKey":"<b64u>"}` (creates the key if none exists, otherwise returns the existing one) |
| `{"cmd":"provision","bundle":{…},"label":"Box 01"}` | setup mode; if already provisioned, only with the same `terminalId` (backend key update, §15.3) | `{"ok":true}` or `{"ok":false,"error":"<reason>"}`. `label` is optional: the Local Name for the scan response (plain ASCII, 1–20 chars, neutral, discovery contract §5.2); without it the current label stays (factory default `Lending Station`). |
| `{"cmd":"factoryReset","confirm":"ERASE"}` | setup mode | wipes keys, config, event log; `{"ok":true}` |

---

## 11. App behaviour

### 11.1 Check-in flow

1. Create `op`, save pending operation (`state = CREATED`).
2. Ticket: use the stored ticket if it is valid for at least 2 more minutes, otherwise `POST /bookings/{id}/tickets` (needs network) → save ticket, terminal public key, terminal update.
3. Connection sequence (§7.2), handshake (§8), verify terminal.
4. `SYNC` with update → upload any carried receipts later.
5. `AUTH_REQ` → `CHALLENGE` → set `state = PROOF_SENT` **before** sending `PROOF`.
6. `RESULT` → verify receipt (§9.6) → save to outbox → `state = DONE` → show success → upload (§11.4).
7. `ERROR` → act per §9.7; final error → `state = FAILED`.

**Ticket prefetch (required, because terminals are often in places without network):**
- As soon as the check-in window opens (`start − 10 min`) and the phone is online, the app fetches a ticket automatically (app start, booking list refresh, background job every 15 min during the window, booking detail screen).
- If the stored ticket has less than 10 min left and the phone is online, the app fetches a new one.
- Tickets are stored in the app database together with the booking and deleted after use or expiry.
- If the user taps "Check in" offline without a valid ticket, the app shows `ble.error.ticket_offline` ("Go online once to prepare your check-in").

### 11.2 Check-out flow

Same as check-in without step 2. It needs the cached terminal public key of the booking. `AUTH_REQ` carries `bid` instead of a ticket.

### 11.3 Unknown results

`state = PROOF_SENT` without a verified receipt or a final error (lost connection, timeout, `STORAGE_ERROR`) is **unknown**. The app MUST:
- keep `op`;
- show "Result unknown – tap to retry at the locker";
- run `QUERY` with the same `op` at the next connection.

`NOT_FOUND` is final: the action did not happen. The app MUST NOT create a new `op` to get around an unknown result.

### 11.4 Synchronization

| Trigger | Action |
|---|---|
| App start (logged in), network regained, after every BLE session, pull-to-refresh on bookings | upload outbox |
| Pending receipts exist | Android WorkManager / iOS BGTask every 15 min with network |

- Upload in batches of ≤ 20 (`POST /terminal-receipts`).
- Remove a receipt from the outbox on `ACCEPTED`, `DUPLICATE` or `REJECTED` (rejected ones are logged, never retried).
- Save each returned terminal update per `tid`; keep only the one with the highest `iat`.
- Receipts carried for other users are uploaded the same way and are never shown in the UI.

### 11.5 Local storage

| Data | Store | Deleted when |
|---|---|---|
| Device key | Keystore / Secure Enclave | app uninstall |
| `deviceId`, `dkid` | app storage | revoked |
| Pending operations (`op`, `bid`, `act`, `tid`, `state`, `createdAt`) | app database | `DONE`/`FAILED` and older than 7 days |
| Receipt outbox | app database | after upload result |
| Terminal cache (`tid`, `rid`, public key) | app database | booking completed or cancelled |
| Terminal updates (per `tid`) | app database | replaced by a newer one |

---

## 12. Backend REST API

All endpoints require a JWT unless stated otherwise. Errors use Problem Details with `code` (as in `booking-api.md`). Objects of other users → `404`.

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
    { "tid": 9, "en": 3,  "status": "REJECTED", "reason": "INVALID_SIGNATURE" }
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
  ├── user/admin cancel before start ─▶ CANCELLED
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
4. `{"cmd":"provision","bundle":{…},"label":"Box 01"}` → `{"ok":true}`. Remove the jumper (or release the button) and restart. LED alive blink.

### 15.2 Take a terminal out of service (FR-05.06)

- **Maintenance:** set `INACTIVE` → no new tickets; receipts are still accepted.
- **Lost or compromised:** set `REMOVED` → no tickets, its receipts are rejected from now on. A replacement is registered as a new terminal for the same resource.

### 15.3 Rotate the backend ticket key

1. Create the next key and set `BLE_TICKET_NEXT_*`.
2. The provisioning bundle now contains both keys. Re-provision every terminal (factory reset is **not** needed: `provision` with a new bundle is allowed in setup mode if `tid` is unchanged).
3. Swap: next → current. Remove the old key after all terminals are updated.

### 15.4 Factory reset

Only after `status` shows `unacked: 0` (all receipts uploaded). Then `factoryReset`, set the old terminal to `REMOVED`, register again (§15.1).

---

## 16. Versioning

- `v` in `HELLO`/`HELLO_ACK` and receipts. v1 terminals accept only `v = 1`.
- Adding optional JSON fields is **compatible** (receivers ignore unknown fields) and does not change `v`.
- Changing signing strings, crypto, framing or meaning of a field requires `v = 2`. A terminal MAY then support both.
- The `BLEBK1` prefix in signing strings changes with the version (`BLEBK2`), so signatures of one version are never valid in another.

---

## 17. Shared test vectors and reference tool (S2)

**`docs/api/ble-test-vectors.json`** contains:

| Section | Content |
|---|---|
| `keys` | fixed private + public keys: backend (`kid tk-test`), terminal, device, app ephemeral, terminal ephemeral |
| `ticket` | claims, JWS string |
| `handshake` | both nonces, `HS` string, terminal signature, `th`, `Z`, `kA2T`, `kT2A` |
| `frames` | 3 plaintext messages per direction with counter, nonce and expected ciphertext‖tag |
| `proof` | challenge, `PROOF` string, a valid signature |
| `receipt` | receipt JSON, `RCPT` string, a valid signature |
| `update` | claims, JWS |
| `negative` | invalid key point, wrong `alg`, padded b64u, wrong counter, bit-flipped tag |

ECDSA signatures are random, so vectors contain signatures to **verify**, not to reproduce. AES-GCM and HKDF outputs MUST match byte for byte.

**`tools/ble-ref/`** (Python 3, `bleak` + `cryptography`):

| Command | Purpose |
|---|---|
| `mint-ticket`, `mint-update` | create tickets/updates with the test backend key (for terminal development) |
| `checkin`, `checkout`, `query` | act as the app against a real terminal |
| `fake-terminal` | act as the terminal (peripheral) for app development, where the OS allows |
| `attack replay`, `attack reuse-ticket`, `attack wrong-device`, `attack wrong-terminal`, `attack clock-rollback`, `attack tamper` | ER-13 demonstrations (S5) |

---

## 18. Implementation map

Each row is a task candidate. Acceptance = the referenced sections behave as specified, with tests.

| ID | Component | Task | Sections |
|---|---|---|---|
| S1 | shared | Accept this contract | all |
| S2 | shared | Test vectors + reference tool | §17 |
| B1 | Backend | Ticket key config, JWS signing (ticket, update) | §5, §6 |
| B2 | Backend | Device registration, list, revoke, auto-revoke oldest | §12.1 |
| B3 | Backend | Terminal admin API + provisioning bundle | §12.4, §15 |
| B4 | Backend | Ticket endpoint with all checks | §12.2 |
| B5 | Backend | Receipt ingestion, dedup, ack, conflicts | §12.3, §13.1, §13.2 |
| B6 | Backend | Scheduled jobs, `BookingFinished` event, audit entries | §13.3–§13.5 |
| B7 | Backend | Migrations | §13.6 |
| A1 | App | Device key + registration lifecycle | §5 |
| A2 | App | BLE connection + framing | §7 |
| A3 | App | Handshake + terminal verification (stage 1) | §8.1 |
| A4 | App | Check-in flow | §9, §11.1 |
| A5 | App | Check-out flow | §11.2 |
| A6 | App | Unknown results + QUERY | §11.3 |
| A7 | App | Outbox, sync, terminal updates | §11.4, §11.5 |
| A8 | App | Encryption (stage 2) | §8.2–§8.3 |
| E1 | Terminal | Setup mode, keygen, provisioning, status | §10.9 |
| E2 | Terminal | GATT server, advertising, framing | §7 |
| E3 | Terminal | Session state machine, rate limit, handshake | §8.1, §10.1 |
| E4 | Terminal | Ticket verification, challenge, proof | §9.3, §9.4, §10.2 |
| E5 | Terminal | Atomic storage, loans, receipts, op log, AUTO_END | §10.3–§10.5 |
| E6 | Terminal | Clock with rollback guard + updates | §10.6 |
| E7 | Terminal | Latch, door contact, LED, buzzer | §10.7 |
| E8 | Terminal | Encryption (stage 2) + hardening | §8.2–§8.3, §10.8 |
| W1 | Web | My devices page | §14 |
| W2 | Web | Admin terminals page | §14, §15 |
| W3 | Web | Admin receipt conflicts page | §14 |
| S4 | shared | End-to-end check-in/out on real hardware | all |
| S5 | shared | Attack demonstrations + test report (ER-13) | §17 |

---

## 19. Decision log

Accepted in the team on 26.11.2026.

| ID | Decision | Status |
|---|---|---|
| D-S1 | Check-out needs no ticket: the terminal authorizes it from its own loan state and a proof with the same device key that checked in. Works fully offline. *Rejected:* a separate check-out ticket (T-003 draft), which would require the phone to be online between check-in and check-out. T-003 text is updated accordingly. | accepted |
| D-S2 | Ticket lifetime: until the end of the check-in window, at most 30 min (`exp = min(iat + 1800, end − 10 min)`); clock skew ±30 s; the app prefetches tickets while online (§11.1). *Reason:* terminals are in places without network; a 5-min ticket would expire on the way. Copy protection does not depend on the lifetime (device-bound, single-use `jti`); only the offline revocation delay grows to ≤ 30.5 min. | accepted |
| D-S3 | Check-in window: `start − 10 min` to `end − 10 min`. Late arrivals can still check in. | accepted |
| D-S4 | JSON messages, max 2048 bytes | accepted |
| D-S5 | No biometric requirement on the device key in v1 (login protects the app) | accepted |
| D-S6 | No denylist on the terminal: blocked devices get no new tickets; offline revocation delay ≤ 1830 s. A blocked device can still check out while its loan is active (it only returns the item). | accepted |
| D-S7 | Overdue loans (end + 15 min) end automatically with `AUTO_END` at the next valid check-in with the door closed; the backend completes still-open loans after end + 24 h as `MISSING_CHECKOUT` | accepted |
| D-S8 | One active terminal per resource; a replacement is allowed after `REMOVED` | accepted |
| D-S9 | BLE channel encryption (ephemeral ECDH P-256, HKDF-SHA256, AES-128-GCM), built in two stages; plain mode only in development builds. *Rationale:* NFR-01.03 and NFR-01.05; signatures alone protect integrity but not confidentiality (booking, resource, time and the static device key would be readable and allow tracking). Same pattern as commercial products (Nuki: Curve25519 + XSalsa20-Poly1305; Tesla phone key: ECDH + 128-bit session key + counters). P-256 because Android Keystore and the Secure Enclave support it in hardware. *Rejected:* signing every message without encryption (≈ 2 person-days less, no confidentiality). | accepted |
| D-S10 | Pricing for no-show, overtime and missing check-out is **not part of this contract** (security only). This contract only delivers `actualStart`, `actualEnd` and `endReason` (§13.4). | out of scope |
| D-S11 | Max 3 active devices; registering a 4th revokes the oldest | accepted |
| D-S12 | Android first, iOS with the same protocol afterwards | accepted |
| D-S14 | Discovery follows the existing `docs/ble-advertising-and-discovery.md` (T-070): service UUID `fd698d10-c5c7-429b-9fb3-18a41dd73998` (already used by the prototypes), no terminal ID in the advertisement (privacy), neutral Local Name. The app identifies the terminal by the signed `tid` in `HELLO_ACK` and tries the next candidate on a mismatch. This replaces the advertising rules of draft 0.2–0.3 (`BLEBK-<tid>`, own UUID). The GATT idle timeout is 15 s (§10.1); the discovery contract leaves it to this contract. | accepted 02.12.2026 (aligns with the accepted T-070 document) |
| D-S15 | Prototype terminal: setup mode by a jumper from the setup pin to GND (planned D4, fixed in the wiring documentation; no button in the box); **no flash or NVS encryption** (board SDK does not enable it, eFuse changes are irreversible). Documented as a known limit with mitigations in §10.8; required for production. | accepted 02.12.2026 |
