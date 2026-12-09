package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.ticket.CheckInAttempt
import kotlinx.serialization.json.JsonObject

/** Durable access operations and their terminal bindings. */
internal class PendingManager(
    private val store: PendingProofStore,
    private val keys: TerminalKeyStore
) {
    /** The unresolved operation after dropping one that already has its receipt. */
    fun current(userId: Long): PendingProofStore.Pending? {
        store.clearIfCompleted(userId)
        return store.pending(userId)
    }

    /** Fails when an unresolved operation exists. */
    fun requireNone(userId: Long) { store.requireNoPending(userId) }

    /** The operation a check-out must continue, or a new one built from the pinned terminal. */
    fun checkOutTarget(identity: DeviceIdentity, bookingId: Long, resourceId: Long): PendingProofStore.Pending {
        store.clearIfCompleted(identity.userId)
        store.pending(identity.userId)?.let { pending ->
            if (pending.bookingId != bookingId || pending.resourceId != resourceId ||
                pending.action != PendingAction.CHECK_OUT) {
                throw BleAccessException(BleAccessError.PENDING_OPERATION)
            }
            return pending
        }
        val pin = keys.pin(identity.userId, bookingId)
            ?: throw BleAccessException(BleAccessError.NOT_CONFIGURED,
                "No pinned terminal key retained for this booking")
        if (pin.resourceId != resourceId) throw BleAccessException(BleAccessError.NO_TERMINAL)
        return PendingProofStore.Pending("", bookingId, pin.terminalId,
            resourceId, pin.publicKey, identity.dkid, action = PendingAction.CHECK_OUT)
    }

    /** Upgrades the three-field marker of earlier app builds using a freshly issued ticket. */
    fun upgradeLegacy(identity: DeviceIdentity, pending: PendingProofStore.Pending,
                      attempt: CheckInAttempt): PendingProofStore.Pending {
        if (attempt.terminalId != pending.terminalId || pending.bookingId <= 0) {
            throw BleAccessException(BleAccessError.PENDING_OPERATION)
        }
        val upgraded = pending.copy(
            resourceId = attempt.resourceId,
            terminalPublicKey = attempt.terminalPublicKey,
            dkid = identity.dkid
        )
        store.mark(identity.userId, upgraded)
        return upgraded
    }

    /** A retried check-in must talk to the same terminal the pending operation was started on. */
    fun requireSameTerminal(pending: PendingProofStore.Pending, attempt: CheckInAttempt) {
        if (attempt.terminalId != pending.terminalId ||
            attempt.terminalPublicKey != pending.terminalPublicKey) {
            throw BleAccessException(BleAccessError.PENDING_OPERATION)
        }
    }

    fun mark(userId: Long, operation: PendingProofStore.Pending) = store.mark(userId, operation)

    fun markRetryable(userId: Long, operationId: String) { store.markRetryable(userId, operationId) }

    fun clearRejected(userId: Long, operationId: String) { store.clearRejected(userId, operationId) }

    /** Stores the verified receipt and clears the marker. */
    fun complete(userId: Long, operationId: String, receipt: JsonObject) {
        store.complete(userId, operationId, receipt.toString())
    }

    /** The signed update kept for the terminal, if any. */
    fun cachedUpdate(terminalId: Long): String? = keys.update(terminalId)
}
