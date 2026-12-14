# BLE recovery and synchronization

This document explains what happens when a BLE access does not go as planned, and how the records
of the offline terminal reach the backend: interrupted operations, retries, a full terminal,
forgotten check-outs and the synchronization of receipts. It describes the implemented system.

The messages and the normal sequences are defined in the [BLE protocol](protocol.md); keys,
signatures and attacks in [security.md](security.md).

## Terms

| Term | Meaning |
|---|---|
| Operation ID (`op`) | A random ID the app creates for one access attempt. A retry sends the same `op`, so the terminal can recognise it. |
| Acknowledgement (`ack`) | The highest event number up to which the backend has stored all receipts of a terminal without a gap. The backend signs it in a terminal update. |
| Courier | A smartphone that carries receipts to the backend and the signed update back. This can be any smartphone with a valid proof, not only the one whose booking the receipt belongs to. |

## Offline model

The terminal has no network connection; the smartphone is online. Every exchange between terminal
and backend goes through a smartphone:

- **Terminal to backend:** receipts, signed by the terminal. Any logged-in user may upload any
  receipt; the backend accepts it only if the terminal signature is valid.
- **Backend to terminal:** terminal updates, signed by the backend, with the acknowledgement and a
  trusted time.

The terminal deletes a receipt only when a signed acknowledgement covers it. Having sent it to a
smartphone is not enough, because the smartphone may lose it.

## Terminal storage

| Data | Storage | Rule |
|---|---|---|
| Loan, events with receipts, operation log, used ticket IDs | LittleFS on flash | Written atomically: temporary file, flush, rename |
| Last seen time, last accepted update, acknowledgement | Non-volatile storage (NVS) | Last seen time every 60 seconds and with every event |
| TLS state and challenge | Memory | Deleted at disconnect |

The flash is small, so the stored data has fixed upper bounds:

| Limit | Value | Reason |
|---|---|---|
| Unacknowledged events | 200; new check-ins are refused from 190 on | The last 10 places are reserved for check-outs, so that an active loan can always be ended. |
| Operation log | All unacknowledged operations and the last 200 acknowledged ones | Needed to recognise retries and to answer `QUERY`. |
| Used ticket IDs | Until 10 minutes after the ticket expiry, at least 64 | After its expiry a ticket is invalid anyway. |
| Receipts per `SYNC_RESULT` | 3 | One BLE message may be at most 2048 bytes long. |

**Store first, then act.** After a valid proof the terminal writes the loan state, the event, the
receipt, the operation and the used ticket ID in one atomic step. Only then does it move the latch
and answer. If the write fails, it answers `STORAGE_ERROR` and does not move the latch.

## Failures during an access

Every error ends the connection; the terminal disconnects two seconds after the `ERROR`. The only
exception is `STORAGE_FULL` after a valid proof (see [Full terminal](#full-terminal)). Before it
connects, the app checks that the ticket is still valid. After the proof it reacts as follows:

| Case | App reaction |
|---|---|
| `STORAGE_FULL` | Synchronizes in the same session and keeps the operation for a retry with the same `op`. |
| `DOOR_OPEN` | Keeps the operation; the user closes the door and retries with the same `op`. |
| `STORAGE_ERROR`, or the connection breaks after the proof | The result is unknown (see below). |
| Any other error | Shows the error and discards the operation. |

A retry is started by the user, not automatically.

## Unknown results

A result is unknown when the app has sent its proof but has neither a verified receipt nor a
definitive rejection. The latch may or may not have moved. The app then keeps the `op` with its
booking and action, shows that the result is unknown, and later connects again and sends `QUERY`
with the same `op` and a new proof. It verifies the returned receipt and uploads it.

The terminal answers a `QUERY` with the saved receipt of that operation, without a new event and
without moving the latch. If it has no record of the operation, it answers `NOT_FOUND`.

The same rule makes every retry safe: if the terminal already knows the `op`, it returns the saved
receipt instead of `TICKET_USED`, `ALREADY_STARTED` or `NO_ACTIVE_LOAN`. If the same `op` arrives
with different details, it answers `OP_CONFLICT`.

## Receipt synchronization

**In a BLE session.** After a valid proof the app reads pending receipts:

1. `SYNC`: the terminal returns up to three receipts, oldest first.
2. The app verifies the terminal signature and the terminal and resource IDs, and stores the
   receipts locally.
3. It uploads them to the backend, which returns a signed terminal update with the new
   acknowledgement.
4. It sends this update with `UPDATE`; the terminal deletes the acknowledged events.
5. Next `SYNC`, until the queue is empty.

The app stops on an error, on an empty queue, on a gap in the event numbers, or if the
acknowledgement does not cover at least the oldest receipt of the batch. It runs at most 70 rounds,
but a connection ends after 60 seconds and the backend accepts at most 30 uploads per minute
and user, so a full queue can need several connections. `SYNC` is only accepted after a valid proof; one `UPDATE` per
connection is also accepted before it, because the backend signature authorizes it.

**On the smartphone.** The app deletes a stored receipt only after the backend answered `ACCEPTED`
or `DUPLICATE`. It uploads its own receipt right after a successful access and courier receipts
right after `SYNC`, and retries the remaining ones when it loads pending operations, for example
after the start. The app keeps the newest signed update per terminal and delivers it at the next
connection if the session was already closed. Receipts of other users are never shown or logged.

## Full terminal

From 190 unacknowledged events the terminal refuses a new check-in with `STORAGE_FULL`, but only
after a valid proof and without closing the connection, so that the app can synchronize. A
check-out may use the reserve up to 200 events. A check-in can need two places: one for an
`AUTO_END` of an overdue loan and one for the check-in.

There is no access only for synchronization. The terminal never deletes unacknowledged receipts to
free space; they stay until a smartphone with a valid proof comes.

## Backend processing

The backend processes every uploaded receipt in its own transaction:

1. The terminal exists and is not `REMOVED`.
2. Signature, format and resource are valid.
3. If a receipt with the same terminal and event number exists: identical means `DUPLICATE`,
   different means `EVENT_CONFLICT`.
4. The receipt is stored and then applied to the booking.

A problem with the booking does not reject the receipt. The backend stores it with a conflict
reason, which admins review on the "Receipt conflicts" page. Examples are a late check-in after the
booking was marked as no-show (`LATE_SYNC`), a check-out before its check-in (`OUT_OF_ORDER`), a
receipt with untrusted time (`UNTRUSTED_TIME`) or a device that does not belong to the booking
owner (`WRONG_DEVICE`).

A scheduled job runs every five minutes:

- A booked booking whose end has passed without a check-in becomes `NO_SHOW`.
- A checked-in booking without an end receipt 24 hours after its end becomes `COMPLETED` with the
  end reason `MISSING_CHECKOUT`. An end receipt that arrives later is stored with the conflict
  reason `LATE_CHECKOUT`.

## Forgotten check-out

A loan is overdue when the terminal clock is trusted and the booking end plus 15 minutes has
passed. The terminal knows the booking end from the check-in ticket. This is sufficient because a
booking can only be changed until 10 minutes before its start, before any ticket is issued.

The terminal then ends the loan on its own with a signed `AUTO_END` receipt, without a new
check-in:

- **Door closed:** the terminal stores the event and locks the latch.
- **Door open:** the loan stays active. The terminal repeats the door-open signal every 10 seconds
  and refuses new check-ins with `DOOR_OPEN` until the door is closed.
- **Full queue or failed write:** the latch stays released and the terminal tries again after
  60 seconds.

The `AUTO_END` receipt waits for the next courier. The backend completes the booking with the end
reason `AUTO_END` and always marks it with the conflict reason `AUTO_END` for admin review.

## Untrusted clock

If the terminal clock is untrusted (see [security.md](security.md)), new check-ins are refused with
`TIME_UNTRUSTED` and loans never become overdue. Check-out and `QUERY` still work; their receipts
carry the time quality "untrusted", which the backend records as `UNTRUSTED_TIME`.

## Known limits

- **No synchronization without a booking.** Receipts reach the backend only when a smartphone with
  a valid proof comes to the terminal.
- **`NOT_FOUND` after pruning.** For an operation older than the last 200 acknowledged ones,
  `NOT_FOUND` does not prove that nothing happened; the app must compare with the booking state in
  the backend.
- **No background upload.** The app uploads pending receipts only at the moments described above.
- **Clock recovery.** An untrusted clock blocks check-ins until the terminal is provisioned again
  (see [security.md](security.md)).

## Implementation

| Part | Code |
|---|---|
| Terminal access, overdue loans and `AUTO_END` | [`access_control.cpp`](../../../terminal/firmware/booking_terminal/src/access/access_control.cpp) |
| Terminal events, receipts and operation log | [`ledger.cpp`](../../../terminal/firmware/booking_terminal/src/access/ledger.cpp), [`flash_store.cpp`](../../../terminal/firmware/booking_terminal/src/access/flash_store.cpp) |
| Terminal requests and update | [`request_handler.cpp`](../../../terminal/firmware/booking_terminal/src/protocol/request_handler.cpp), [`terminal_update.cpp`](../../../terminal/firmware/booking_terminal/src/protocol/terminal_update.cpp) |
| App access and unknown results | [`AccessManager.kt`](../../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/access/AccessManager.kt), [`PendingProofStore.kt`](../../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/pending/PendingProofStore.kt) |
| App synchronization and courier receipts | [`ReceiptSyncService.kt`](../../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/pending/ReceiptSyncService.kt), [`CourierOutbox.kt`](../../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/pending/CourierOutbox.kt) |
| Backend receipt upload | [`ReceiptController.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket/ReceiptController.java), [`ReceiptUploadService.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/ticket/internal/ReceiptUploadService.java) |
| Backend scheduled job | [`BookingExpiry.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/booking/internal/BookingExpiry.java), [`BookingExpiryJob.java`](../../../backend/src/main/java/ch/hslu/blebooking/backend/booking/internal/BookingExpiryJob.java) |
