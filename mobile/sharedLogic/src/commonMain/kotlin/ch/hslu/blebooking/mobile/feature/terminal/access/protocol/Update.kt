package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.BleTerminalUpdateStatus
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.UpdateRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.UpdateResponse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Sends the signed backend update (`UPDATE`) and validates the terminal's `UPDATE_RESULT`. */
internal class Update(override val request: UpdateRequest) : ProtocolOperation<UpdateResponse> {
    override val name = "UPDATE"
    override val timeoutMs = 5_000L
    override val timeoutError = BleError.UPDATE_TIMEOUT
    override val rejectionError: BleError? = BleError.TERMINAL_REJECTED_UPDATE

    override suspend fun buildRequest(): JsonObject = buildJsonObject {
        put("t", "UPDATE")
        put("update", request.signedUpdate)
    }

    override fun parseResponse(reply: JsonObject): UpdateResponse {
        if (reply.stringField("t") != "UPDATE_RESULT") throw BleConnectionException(BleError.INVALID_MESSAGE)
        return UpdateResponse(
            when (reply.stringField("status")) {
                "APPLIED" -> BleTerminalUpdateStatus.APPLIED
                "IGNORED" -> BleTerminalUpdateStatus.IGNORED
                else -> throw BleConnectionException(BleError.INVALID_MESSAGE)
            }
        )
    }
}
