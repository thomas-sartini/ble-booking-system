# BLE Access Protocol

This document describes how the mobile app and the door terminal communicate over Bluetooth Low Energy (BLE) for check-in and check-out: the BLE interface, the messages, the signed data objects and the normal flows. It covers protocol version 4, revision 0.10.

Related documents: how the app finds a terminal is described in [advertising and discovery](advertising-and-discovery.md), why the protocol is secure in [BLE security](security.md), and what happens when something goes wrong in [recovery and sync](recovery-and-sync.md). The detailed contract with all rules and the decision log is kept in the [archive](../../old/api/ble-protocol.md).

## Overview

The terminal has no network connection. The smartphone is online and carries signed data in both directions:

```mermaid
flowchart LR
    backend["Backend"] -- "ticket, terminal update" --> app["Mobile app"]
    app -- "receipts" --> backend
    app <-- "BLE: messages inside TLS" --> terminal["Terminal (offline)"]
```

1. Before the check-in, the app gets a **ticket** from the backend.
2. At the terminal, the app presents the ticket and proves that it holds the device key named in the ticket.
3. The terminal checks everything offline, stores a signed **receipt** and moves the latch.
4. The app uploads the receipt to the backend and returns the backend's confirmation to the terminal.

## BLE interface

| Element | Value |
|---|---|
| Service | BLE Booking Service `fd698d10-c5c7-429b-9fb3-18a41dd73998` |
| Characteristic | `3f596a06-9996-4c2c-86a0-2ab2dcf73531`, read-only. Contains the number (PSM) of the L2CAP channel. |
| Data channel | One L2CAP channel per connection, opened without BLE pairing |
| Encryption | TLS over the channel. Implemented profile: TLS 1.2 with ECDHE-ECDSA and AES-128-GCM. The app accepts the terminal only if its key matches the key from the backend. |
| Message format | One JSON object per message, at most 2048 bytes, separated according to RFC 7464 (`0x1E` before and `0x0A` after each message) |

GATT is only used to read the channel number. All messages are sent over the L2CAP channel inside TLS. The terminal accepts one connection at a time and ends it after 60 seconds at the latest.

## Data objects

### Ticket

Issued by the backend and signed with its ticket key (JWS, ES256). A ticket allows exactly one check-in.

| Field | Meaning |
|---|---|
| `jti` | Ticket ID; a ticket can only be used once |
| `bid`, `rid`, `tid` | Booking, resource and terminal |
| `act` | Always `CHECK_IN` |
| `dpk` | Public key of the phone that may use the ticket |
| `bend` | End of the booking |
| `iat`, `nbf`, `exp` | Issue time and validity: at most 30 minutes, and never beyond 10 minutes before the booking end |

### Receipt

Created and signed by the terminal for every event. The backend changes the booking based on the receipts and bills the actual usage.

| Field | Meaning |
|---|---|
| `tid`, `rid`, `en` | Terminal, resource and consecutive event number |
| `act` | `CHECK_IN`, `CHECK_OUT` or `AUTO_END` |
| `bid`, `dkid` | Booking and ID of the device key |
| `op`, `jti` | Operation ID and ticket ID, `-` if not applicable |
| `ts`, `tq` | Terminal time and whether this time is trusted (`T`) or not (`U`) |
| `v`, `sig` | Receipt version (`1`) and the terminal's signature |

```json
{"v":1,"tid":7,"rid":3,"en":42,"op":"5f0c3d1e-…","act":"CHECK_IN","bid":1234,
 "dkid":"Qm9iX3Rlc3Rfa2V5XzEyMw","jti":"9b1e6c2a-…","ts":1796304712,"tq":"T","sig":"…"}
```

### Terminal update

Issued by the backend (JWS, ES256) for one terminal. It contains the terminal ID `tid`, the current time `iat`, and `ack`, the highest event number the backend has received without gaps. The terminal deletes confirmed receipts and corrects its clock with it.

### Proof

The phone signs a text with its device key that combines a random challenge from the terminal with the operation, booking, terminal and ticket: `BLEBK4|PROOF|-|<challenge>|<op>|<act>|<bid>|<tid>|<rid>|<jti>`. A copied ticket is therefore useless without the phone's key.

## Messages

Every message has its type in the field `t`.

| Message | Direction | Purpose | Example |
|---|---|---|---|
| `HELLO` / `HELLO_ACK` | App → terminal → app | Confirm protocol version, terminal and resource | `{"t":"HELLO","v":4}` · `{"t":"HELLO_ACK","v":4,"tid":7,"rid":3}` |
| `UPDATE` / `UPDATE_RESULT` | App → terminal → app | Deliver a terminal update | `{"t":"UPDATE","update":"<JWS>"}` · `{"t":"UPDATE_RESULT","status":"APPLIED"}` |
| `AUTH_REQ` | App → terminal | Request an action: `CHECK_IN` with ticket, `CHECK_OUT` with booking ID, or `QUERY` for an earlier operation | `{"t":"AUTH_REQ","op":"5f0c…","act":"CHECK_IN","ticket":"<JWS>"}` |
| `CHALLENGE` | Terminal → app | Random value, valid for 10 seconds | `{"t":"CHALLENGE","c":"q9Vf…"}` |
| `PROOF` | App → terminal | Signature of the device key | `{"t":"PROOF","op":"5f0c…","sig":"Tz4k…"}` |
| `RESULT` | Terminal → app | Signed receipt of the action | `{"t":"RESULT","receipt":{…}}` |
| `SYNC` / `SYNC_RESULT` | App → terminal → app | Fetch up to 3 pending receipts, only after a valid proof | `{"t":"SYNC"}` · `{"t":"SYNC_RESULT","receipts":[…]}` |
| `ERROR` | Terminal → app | Reject the request, then close the connection | `{"t":"ERROR","code":"TICKET_EXPIRED"}` |

Only one action (`AUTH_REQ`) is allowed per connection.

## Flows

### Check-in

```mermaid
sequenceDiagram
    participant Backend
    participant App
    participant Terminal
    App->>Backend: POST /bookings/{id}/tickets
    Backend-->>App: Ticket, terminal key, terminal update
    App->>Terminal: Connect, open L2CAP channel, TLS (terminal key checked)
    App->>Terminal: HELLO
    Terminal-->>App: HELLO_ACK
    App->>Terminal: UPDATE
    Terminal-->>App: UPDATE_RESULT
    App->>Terminal: AUTH_REQ (CHECK_IN, ticket)
    Terminal-->>App: CHALLENGE
    App->>Terminal: PROOF
    Note over Terminal: Check, store receipt, release latch
    Terminal-->>App: RESULT (receipt)
    App->>Backend: POST /terminal-receipts
    Backend-->>App: Terminal update (confirmation)
    App->>Terminal: SYNC / UPDATE (pending receipts, confirmation)
```

A ticket can be requested from 10 minutes before the start until 10 minutes before the end of the booking. The app creates the operation ID `op` before it starts and keeps it until the result is known.

### Check-out

The check-out needs **no ticket**. The app sends `AUTH_REQ` with `CHECK_OUT` and the booking ID and signs the challenge with the same device key that was used for the check-in. The terminal checks that this loan is active and that the door is closed, stores the receipt and locks the latch. The rest of the flow is the same as for the check-in.

### Synchronization

After a valid proof, the app fetches pending receipts with `SYNC`, uploads them to the backend and returns the backend's confirmation with `UPDATE`. The terminal then deletes the confirmed receipts. The phone also carries receipts of other users, without showing them. Details: [recovery and sync](recovery-and-sync.md).

## Terminal behaviour

### Connection phases

| Phase | Waits for | Time limit |
|---|---|---|
| Channel | L2CAP channel | 10 s |
| TLS | Handshake | 10 s |
| Hello | `HELLO` | 5 s |
| Ready | `UPDATE` or `AUTH_REQ` | 15 s without a message |
| Proof | `PROOF` | 10 s |
| Sync | `SYNC` or `UPDATE` | 15 s without a message |

The whole connection ends after 60 seconds. Afterwards the terminal advertises again.

### Checks at check-in

The terminal checks the ticket in this order: signature and format, own terminal and resource, trusted clock, validity time (with 30 seconds tolerance) and the phone's public key. After the proof it checks that the ticket was not used before, that the booking was not already checked in here and that no other loan is active.

### Record first, then act

After all checks, the terminal writes the loan, the receipt, the operation and the used ticket ID **in one atomic write**. Only then does it move the latch and send `RESULT`. If the write fails, the latch does not move.

If the app repeats a request with the same operation ID, the terminal returns the saved receipt instead of performing the action again.

### Loans and automatic end

A loan is overdue 15 minutes after the booking end. The terminal then ends it with an `AUTO_END` receipt and locks the latch:

- **Revision 0.10:** the terminal ends the loan by itself as soon as the door is closed. While the door is open, it warns with LED and buzzer. No new check-in is possible until the loan is ended.
- **Current firmware (revision 0.9):** the loan is ended at the next valid check-in for another booking. The time-based end is being implemented (T-120).

The terminal only knows the booking end from the ticket. This is sufficient because bookings can only be extended until 10 minutes before the start, before any ticket is issued.

### Feedback

| Situation | Latch | LED | Buzzer |
|---|---|---|---|
| Waiting | locked | green blink every 5 s | – |
| Check-in successful | released during the loan | green 3 s | 1 short |
| Check-out or automatic end | locked | green 3 s | 1 short |
| Request rejected | unchanged | red 2 s | 3 short |
| Door open at check-out | unchanged | yellow 3 s | 2 long |
| Overdue loan, door open (0.10) | unchanged | yellow blink | 2 long every 30 s |
| Clock untrusted or storage almost full | – | yellow blink every 5 s | – |

## Error codes

| Code | Meaning |
|---|---|
| `UNSUPPORTED_VERSION` | Protocol version not supported |
| `BAD_MESSAGE` | Invalid message or wrong order |
| `NOT_AUTHENTICATED` | `SYNC` before a valid proof |
| `TICKET_INVALID` | Ticket signature or format wrong |
| `TICKET_NOT_YET_VALID` / `TICKET_EXPIRED` | Ticket not yet or no longer valid |
| `TICKET_USED` | Ticket already used |
| `WRONG_TERMINAL` | Ticket for another terminal |
| `TIME_UNTRUSTED` | Terminal clock not trusted |
| `CHALLENGE_EXPIRED` | Proof arrived after 10 seconds |
| `PROOF_INVALID` | Signature of the device key wrong |
| `OP_CONFLICT` | Operation ID reused for another action |
| `RESOURCE_IN_USE` | Another loan is active |
| `ALREADY_STARTED` | Booking already checked in at this terminal |
| `NO_ACTIVE_LOAN` | No matching loan for the check-out |
| `DOOR_OPEN` | Door must be closed |
| `NOT_FOUND` | `QUERY` for an unknown operation |
| `STORAGE_FULL` | Too many unconfirmed receipts; synchronization is still possible |
| `STORAGE_ERROR` | Terminal storage failed |
| `RATE_LIMITED` | Too many failed attempts; blocked for 60 seconds |

How the app reacts to each error is described in [recovery and sync](recovery-and-sync.md).

## Test vectors

The file [`tools/ble-ref/ble-test-vectors.json`](../../../tools/ble-ref/ble-test-vectors.json) contains fixed test keys, tickets, terminal updates and receipts. The backend, the Android app and the terminal verify their implementations against it, so all three agree on encodings and signatures. The Python tool in [`tools/ble-ref`](../../../tools/ble-ref) creates tickets and updates for development. The sections on the former custom encryption of protocol version 1 are no longer used. TLS, message framing and the connection phases are tested in the terminal's host tests and in the app tests.

## Implementation

| Component | Code | Status |
|---|---|---|
| Terminal | [`terminal/firmware/booking_terminal/src`](../../../terminal/firmware/booking_terminal/src) | Revision 0.9 implemented; time-based automatic end in progress |
| Android app | [`mobile/androidApp/…/ble`](../../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ble), [`mobile/sharedLogic/…/terminal/access`](../../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/access) | Implemented and tested with the terminal |
| iOS app | [`mobile/iosApp/iosApp/BLE`](../../../mobile/iosApp/iosApp/BLE) | Discovery implemented; connection in progress |
| Backend | [`backend/…/ticket`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket) | Tickets, terminal updates and receipt upload implemented |
