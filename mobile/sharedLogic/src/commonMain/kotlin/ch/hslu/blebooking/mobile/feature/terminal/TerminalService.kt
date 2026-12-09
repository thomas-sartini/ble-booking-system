package ch.hslu.blebooking.mobile.feature.terminal

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.session.SessionService
import ch.hslu.blebooking.mobile.feature.terminal.access.AccessManager
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.terminal.model.PendingOperationInfo
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingAction
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.pending.ReceiptSyncService
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketManager
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Each operation reads and updates its marker under one registered-device session. */
internal class TerminalService(
    private val session: SessionService,
    private val tickets: TicketManager,
    private val pending: PendingManager,
    private val sync: ReceiptSyncService,
    private val access: AccessManager
) {
    suspend fun getPendingOperationInfo(): PendingOperationInfo? =
        session.withRegisteredDevice { identity ->
            val operation = pending.current(identity.userId)
            sync.retryPending(identity.userId)
            operation?.let { PendingOperationInfo(it.bookingId, it.resourceId, it.action.name) }
        }

    suspend fun recoverPendingOperation(terminal: Terminal): BleAccessResult =
        session.withRegisteredDevice { identity ->
            val operation = pending.current(identity.userId)
                ?: throw BleAccessException(BleAccessError.INVALID_TICKET_RESPONSE)
            resume(identity, terminal, operation, null)
        }

    suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult {
        val target = validate(booking, terminal)
        return session.withRegisteredDevice { identity ->
            val saved = pending.current(identity.userId)
            if (saved == null) {
                access.checkIn(tickets.issueAndPin(identity, target.bookingId, target.resourceId, terminal))
            } else {
                if (saved.action != PendingAction.CHECK_IN || saved.bookingId != target.bookingId ||
                    (saved.terminalPublicKey.isNotBlank() && saved.resourceId != target.resourceId)) {
                    throw BleAccessException(BleAccessError.PENDING_OPERATION)
                }
                resume(identity, terminal, saved, booking)
            }
        }
    }

    suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult {
        val target = validate(booking, terminal)
        return session.withRegisteredDevice { identity ->
            val saved = pending.checkOutTarget(identity, target.bookingId, target.resourceId)
            if (saved.op.isBlank()) {
                access.checkOut(identity, terminal, saved, retry = false)
            } else {
                resume(identity, terminal, saved, booking)
            }
        }
    }

    suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) {
        val target = validate(booking, terminal)
        session.withRegisteredDevice { identity ->
            pending.requireNone(identity.userId)
            tickets.issueAndPin(identity, target.bookingId, target.resourceId, terminal)
        }
    }

    /** Unknown outcomes are queried. Only an explicit retry marker permits another proof. */
    private suspend fun resume(
        identity: DeviceIdentity,
        terminal: Terminal,
        saved: PendingProofStore.Pending,
        booking: Booking?
    ): BleAccessResult {
        val operation = if (saved.terminalPublicKey.isBlank()) {
            val attempt = tickets.issue(identity, saved.bookingId, terminal, booking?.resourceId?.toLongOrNull())
            pending.upgradeLegacy(identity, saved, attempt)
        } else saved

        if (identity.dkid != operation.dkid) throw BleAccessException(BleAccessError.PENDING_OPERATION)
        if (!operation.retryable) return access.recover(identity, booking, terminal, operation)
        return when (operation.action) {
            PendingAction.CHECK_OUT -> access.checkOut(identity, terminal, operation, retry = true)
            PendingAction.CHECK_IN -> {
                val attempt = tickets.issue(identity, operation.bookingId, terminal, operation.resourceId)
                pending.requireSameTerminal(operation, attempt)
                access.checkIn(attempt, operation.op)
            }
        }
    }

    private data class Target(val bookingId: Long, val resourceId: Long)

    private suspend fun validate(booking: Booking, terminal: Terminal): Target {
        currentCoroutineContext().ensureActive()
        val bookingId = booking.id.toLongOrNull()
        val resourceId = booking.resourceId.toLongOrNull()
        if (bookingId == null || bookingId <= 0 || resourceId == null || resourceId <= 0 ||
            terminal.deviceRef.isBlank()) {
            throw MobileCoreException(
                MobileCoreErrorCode.VALIDATION_ERROR,
                "A valid booking, resource and native terminal reference are required"
            )
        }
        return Target(bookingId, resourceId)
    }
}
