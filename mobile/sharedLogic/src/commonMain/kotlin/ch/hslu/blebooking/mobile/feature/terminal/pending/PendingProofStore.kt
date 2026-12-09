package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** Durable marker written before PROOF. A later QUERY/reconciliation flow must clear it. */
internal class PendingProofStore(private val storage: SecureStorage) {
    data class Pending(val op: String, val bookingId: Long, val terminalId: Long,
                       val resourceId: Long, val terminalPublicKey: String, val dkid: String,
                       val retryable: Boolean = false, val action: PendingAction = PendingAction.CHECK_IN)

    fun pending(userId: Long): Pending? = read(userId)?.let(PendingOperationCodec::decode)

    fun requireNoPending(userId: Long) {
        clearIfCompleted(userId)
        if (read(userId) != null) throw BleAccessException(BleAccessError.PENDING_OPERATION)
    }

    fun clearIfCompleted(userId: Long) {
        val raw = read(userId) ?: return
        val op = raw.substringBefore('|')
        if (readReceipt(userId, op) != null) {
            outbox(userId).add(op)
            removePending(userId)
        }
    }

    fun clearRejected(userId: Long, operationId: String) {
        if (read(userId)?.substringBefore('|') == operationId) removePending(userId)
    }

    fun markRetryable(userId: Long, operationId: String) {
        val saved = pending(userId)
        if (saved == null || saved.op != operationId || saved.terminalPublicKey.isBlank()) {
            throw BleAccessException(BleAccessError.PENDING_OPERATION)
        }
        mark(userId, saved.copy(retryable = true))
    }

    fun mark(userId: Long, operation: Pending) {
        try {
            storage.save(key(userId), PendingOperationCodec.encode(operation))
        } catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR, "Could not persist access operation", e)
        }
    }

    fun complete(userId: Long, operationId: String, receipt: String) {
        try {
            storage.save(receiptKey(userId, operationId), receipt)
            outbox(userId).add(operationId)
            storage.remove(key(userId))
        } catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                "Could not persist verified check-in receipt", e)
        }
    }

    fun readReceipt(userId: Long, operationId: String): String? = try {
        storage.get(receiptKey(userId, operationId))
    } catch (e: Exception) {
        throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
            "Could not read check-in receipt", e)
    }

    fun removeReceipt(userId: Long, operationId: String) {
        try {
            storage.remove(receiptKey(userId, operationId))
            outbox(userId).remove(operationId)
        }
        catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                "Could not remove uploaded check-in receipt", e)
        }
    }

    private fun removePending(userId: Long) {
        try { storage.remove(key(userId)) }
        catch (e: Exception) {
            throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
                "Could not clear completed check-in marker", e)
        }
    }

    private fun read(userId: Long): String? = try {
        storage.get(key(userId))
    } catch (e: Exception) {
        throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR,
            "Could not read pending check-in", e)
    }

    // Keep the old storage key so operations saved by earlier app versions remain recoverable.
    private fun key(userId: Long) = "ble_pending_checkin_$userId"
    private fun receiptKey(userId: Long, op: String) = "ble_receipt_${userId}_$op"

    fun ownOutbox(userId: Long): List<String> = outbox(userId).list()
    private fun outbox(userId: Long) = StorageIndex(storage, "ble_own_outbox_$userId", "Could not read receipt outbox")
}
