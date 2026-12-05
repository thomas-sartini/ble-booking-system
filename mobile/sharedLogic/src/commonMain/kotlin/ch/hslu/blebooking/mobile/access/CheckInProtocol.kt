package ch.hslu.blebooking.mobile.access

import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.model.BleAccessResult
import ch.hslu.blebooking.mobile.model.error.BleAccessError
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.ticket.CheckInAttempt

/**
 * Internal handoff to the secure BLE protocol, not a native API or an application coordinator.
 * AccessService owns online preparation. A future implementation consumes the attempt immediately,
 * checks expiry again before AUTH_REQ, authenticates the expected terminal/key and sends the exact
 * signed ticket/update. It must not retain the ticket after this call or repeat an uncertain operation.
 */
internal fun interface CheckInProtocol {
    suspend fun authorize(transport: BleManager, attempt: CheckInAttempt): BleAccessResult

    companion object {
        /** No insecure connection or synthetic success while handshake/receipt support is absent. */
        val Unimplemented = CheckInProtocol { _, _ -> throw BleAccessException(BleAccessError.NOT_IMPLEMENTED) }
    }
}
