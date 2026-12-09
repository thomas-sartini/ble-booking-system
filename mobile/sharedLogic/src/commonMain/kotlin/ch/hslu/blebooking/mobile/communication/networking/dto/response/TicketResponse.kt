package ch.hslu.blebooking.mobile.communication.networking.dto.response

import ch.hslu.blebooking.mobile.communication.networking.dto.entity.TicketTerminal
import kotlinx.serialization.Serializable

@Serializable
internal data class TicketResponse(
    val ticket: String,
    val expiresAt: String,
    val terminal: TicketTerminal,
    val terminalUpdate: String
) {
    override fun toString(): String = "TicketResponse(terminalId=${terminal.id})"
}
