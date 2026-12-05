package ch.hslu.blebooking.mobile.communication.dto.model

import kotlinx.serialization.Serializable

@Serializable
internal data class TicketTerminal(val id: Long, val resourceId: Long, val publicKey: String)
