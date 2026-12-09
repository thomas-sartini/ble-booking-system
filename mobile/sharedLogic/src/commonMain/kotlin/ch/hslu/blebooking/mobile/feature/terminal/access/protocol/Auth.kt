package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.AuthRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.AuthResponse
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Sends `AUTH_REQ` (check-in, check-out or query) and validates the terminal's fresh `CHALLENGE`. */
internal class Auth(override val request: AuthRequest) : ProtocolOperation<AuthResponse> {
    override val name = "AUTH_REQ"
    override val timeoutMs = 5_000L
    override val timeoutError = BleError.AUTH_REQUEST_TIMEOUT
    override val rejectionError: BleError? = BleError.TERMINAL_REJECTED_AUTH_REQUEST

    override suspend fun buildRequest(): JsonObject {
        if (!operationIdPattern.matches(request.operationId)) throw BleConnectionException(BleError.INVALID_STATE)
        return buildJsonObject {
            put("t", "AUTH_REQ")
            put("op", request.operationId)
            when (request) {
                is AuthRequest.CheckIn -> {
                    put("act", "CHECK_IN")
                    put("ticket", request.ticket)
                }
                is AuthRequest.CheckOut -> {
                    if (request.bookingId <= 0) throw BleConnectionException(BleError.INVALID_STATE)
                    put("act", "CHECK_OUT")
                    put("bid", request.bookingId)
                }
                is AuthRequest.Query -> put("act", "QUERY")
            }
        }
    }

    override fun parseResponse(reply: JsonObject): AuthResponse {
        val encoded = reply.stringField("c")
        if (reply.stringField("t") != "CHALLENGE" || encoded == null || !encoded.isValidChallenge()) {
            throw BleConnectionException(BleError.INVALID_MESSAGE)
        }
        return AuthResponse(request.operationId, encoded)
    }

    private companion object {
        val operationIdPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

        fun String.isValidChallenge(): Boolean = try {
            val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            val decoded = base64.decode(this)
            decoded.size == 32 && base64.encode(decoded) == this
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
