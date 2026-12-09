package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.SyncRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.SyncResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Requests stored receipts from the terminal (`SYNC`) and validates the `SYNC_RESULT` batch. */
internal class Sync(override val request: SyncRequest = SyncRequest) : ProtocolOperation<SyncResponse> {
    override val name = "SYNC"
    override val timeoutMs = 5_000L
    override val timeoutError = BleError.TIMEOUT
    override val rejectionError: BleError? = null

    override suspend fun buildRequest(): JsonObject = buildJsonObject { put("t", "SYNC") }

    override fun parseResponse(reply: JsonObject): SyncResponse {
        val type = reply.stringField("t")
        if (type == "ERROR") throw BleConnectionException(BleError.INVALID_STATE)
        val receipts = reply["receipts"] as? JsonArray ?: throw BleConnectionException(BleError.INVALID_MESSAGE)
        if (type != "SYNC_RESULT" || receipts.size > 3) throw BleConnectionException(BleError.INVALID_MESSAGE)
        return SyncResponse(receipts.map { it as? JsonObject ?: throw BleConnectionException(BleError.INVALID_MESSAGE) })
    }
}
