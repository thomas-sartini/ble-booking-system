package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.BleSessionManager
import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.CommunicationResponse
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs one [ProtocolOperation]: sends its request, waits for the reply within the operation's
 * timeout, parses the JSON, turns a terminal ERROR into the operation's rejection error and
 * hands every other reply to [ProtocolOperation.parseResponse].
 */
internal suspend fun <Rs : CommunicationResponse> BleSessionManager.execute(operation: ProtocolOperation<Rs>): Rs {
    val response = withTimeoutOrNull(operation.timeoutMs) {
        sendMessage(operation.buildRequest().toString())
        receiveMessage()
    } ?: throw BleConnectionException(operation.timeoutError)

    val reply = parseJsonObject(response) ?: throw BleConnectionException(BleError.INVALID_MESSAGE)

    val rejection = operation.rejectionError
    if (rejection != null && reply.stringField("t") == "ERROR") {
        val code = reply.stringField("code")?.takeIf { errorCodePattern.matches(it) }
            ?: throw BleConnectionException(BleError.INVALID_MESSAGE)
        throw BleConnectionException(rejection, "Terminal replied to ${operation.name} with ERROR: $code")
    }
    return operation.parseResponse(reply)
}
