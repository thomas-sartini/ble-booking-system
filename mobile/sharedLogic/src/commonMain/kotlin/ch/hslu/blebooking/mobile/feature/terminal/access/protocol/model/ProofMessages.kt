package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

import kotlinx.serialization.json.JsonObject

/** What the proof is for; the terminal signs its decision over this value. */
internal enum class ProofAction { CHECK_IN, CHECK_OUT, QUERY }

/** `PROOF`: the data the device proves. The signature itself is produced by the operation. */
internal data class ProofRequest(
    val challenge: AuthResponse,
    val action: ProofAction,
    val bookingId: Long,
    val terminalId: Long,
    val resourceId: Long,
    val ticketId: String = "-"
) : CommunicationRequest

/** The terminal's reply to a `PROOF`, already checked for protocol-level validity. */
internal sealed interface ProofResponse : CommunicationResponse {
    /** A `RESULT`; its receipt still has to be verified by the caller. */
    data class Result(val message: JsonObject) : ProofResponse
    /** The terminal reported `STORAGE_FULL`; the same operation can be retried after a sync. */
    data object StorageFull : ProofResponse
    /** No usable answer: the terminal may or may not have committed the operation. */
    data object NoReply : ProofResponse
}
