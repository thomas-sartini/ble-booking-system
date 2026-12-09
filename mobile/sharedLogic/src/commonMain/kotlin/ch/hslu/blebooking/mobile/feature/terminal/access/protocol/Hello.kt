package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.HelloRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.HelloResponse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Initial identification: sends `HELLO` and checks that the `HELLO_ACK` carries the expected
 * protocol version, terminal ID and resource ID. No ticket, update or proof is sent here.
 */
internal class Hello(override val request: HelloRequest) : ProtocolOperation<HelloResponse> {
    override val name = "HELLO"
    override val timeoutMs = 5_000L
    override val timeoutError = BleError.HELLO_TIMEOUT
    override val rejectionError: BleError? = null

    override suspend fun buildRequest(): JsonObject = buildJsonObject {
        put("t", "HELLO")
        put("v", PROTOCOL_VERSION)
    }

    override fun parseResponse(reply: JsonObject): HelloResponse {
        val terminalId = reply.longField("tid")
        val resourceId = reply.longField("rid")
        val valid = reply.stringField("t") == "HELLO_ACK" &&
            reply.longField("v") == PROTOCOL_VERSION &&
            terminalId != null && resourceId != null
        if (!valid) throw BleConnectionException(BleError.INVALID_MESSAGE)
        if (terminalId != request.expectedTerminalId || resourceId != request.expectedResourceId) {
            throw BleConnectionException(BleError.TERMINAL_AUTHENTICATION_FAILED)
        }
        return HelloResponse(terminalId, resourceId)
    }

    private companion object {
        const val PROTOCOL_VERSION = 4L
    }
}
