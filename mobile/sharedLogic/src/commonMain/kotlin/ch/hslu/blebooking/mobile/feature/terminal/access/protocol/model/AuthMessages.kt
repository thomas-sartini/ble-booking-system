package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * `AUTH_REQ`: asks the terminal for a challenge. One variant per action; a null retry ID
 * starts a new operation, a given one repeats it.
 */
internal sealed class AuthRequest(val operationId: String) : CommunicationRequest {
    class CheckIn(val ticket: String, retryOperationId: String? = null) :
        AuthRequest(retryOperationId ?: newOperationId())

    class CheckOut(val bookingId: Long, retryOperationId: String? = null) :
        AuthRequest(retryOperationId ?: newOperationId())

    class Query(operationId: String) : AuthRequest(operationId)

    private companion object {
        @OptIn(ExperimentalUuidApi::class)
        fun newOperationId(): String = Uuid.random().toString()
    }
}

/** `CHALLENGE`: the terminal's fresh challenge for the operation. */
internal data class AuthResponse(val operationId: String, val challenge: String) : CommunicationResponse
