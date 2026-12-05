package ch.hslu.blebooking.mobile.communication.dto.response

import ch.hslu.blebooking.mobile.communication.dto.model.TicketTerminal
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
