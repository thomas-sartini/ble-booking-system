package ch.hslu.blebooking.mobile.feature.terminal.ticket

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import kotlin.time.Instant

/** Validated online data scoped to one invocation. Never persist, log or expose to native UI. */
internal class CheckInAttempt(
    val bookingId: Long,
    val identity: DeviceIdentity,
    val target: Terminal,
    val ticket: String,
    val ticketId: String,
    val expiresAt: Instant,
    val terminalId: Long,
    val resourceId: Long,
    val terminalPublicKey: String,
    val terminalUpdate: String
) {
    override fun toString(): String = "CheckInAttempt(bookingId=$bookingId, terminalId=$terminalId)"
}
