package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore.Pending

/** Reads legacy markers and keeps the deployed format compatible with older clients. */
internal object PendingOperationCodec {
    fun decode(raw: String): Pending {
        val fields = raw.split('|')
        if (fields.size == 3) return Pending(fields[0], fields[1].toLongOrNull() ?: 0,
            fields[2].toLongOrNull() ?: 0, 0, "", "")
        if (fields.size !in 6..8) throw BleAccessException(BleAccessError.PENDING_OPERATION,
            "An older check-in operation requires manual reconciliation")
        return Pending(fields[0], fields[1].toLongOrNull() ?: 0,
            fields[2].toLongOrNull() ?: 0, fields[3].toLongOrNull() ?: 0, fields[4], fields[5],
            fields.getOrNull(6) == "R", if (fields.getOrNull(7) == "O") PendingAction.CHECK_OUT else PendingAction.CHECK_IN)
    }

    fun encode(operation: Pending): String = with(operation) {
        val marker = "$op|$bookingId|$terminalId|$resourceId|$terminalPublicKey|$dkid"
        val state = if (retryable) "R" else "N"
        when {
            action == PendingAction.CHECK_OUT -> "$marker|$state|O"
            retryable -> "$marker|R"
            else -> marker
        }
    }
}
