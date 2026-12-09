package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.CommunicationRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.CommunicationResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * One request/response step of the app-terminal protocol (HELLO, UPDATE, AUTH_REQ, PROOF, SYNC).
 *
 * An operation holds its [request], knows how to turn it into the JSON message and how to
 * validate the terminal's reply into a typed [Rs]. Sending, waiting, timeouts and the generic
 * ERROR handling are common to every step and belong to whoever executes the operation.
 *
 * @param Rs the validated response type of this step.
 */
internal interface ProtocolOperation<Rs : CommunicationResponse> {

    /** The request this operation sends. */
    val request: CommunicationRequest

    /** Message type sent to the terminal, e.g. "HELLO". */
    val name: String

    /** Maximum time to wait for the terminal's reply after the request is sent. */
    val timeoutMs: Long

    /** Error reported when no reply arrives within [timeoutMs]. */
    val timeoutError: BleError

    /**
     * Error reported when the terminal answers with a well-formed ERROR message,
     * or null when this step does not expect the terminal to reject it.
     */
    val rejectionError: BleError?

    /** Builds the JSON message from [request]. Suspending because PROOF must sign first. */
    suspend fun buildRequest(): JsonObject

    /**
     * Validates the terminal's reply and returns the typed response.
     * Throws a connection exception with an invalid-message error when the reply is not valid.
     */
    fun parseResponse(reply: JsonObject): Rs
}

internal val errorCodePattern = Regex("[A-Z][A-Z0-9_]{0,31}")

internal fun parseJsonObject(raw: String): JsonObject? =
    try { Json.parseToJsonElement(raw) as? JsonObject } catch (_: IllegalArgumentException) { null }

internal fun JsonObject.stringField(name: String): String? {
    val value = this[name] as? JsonPrimitive ?: return null
    return value.content.takeIf { value.isString }
}

internal fun JsonObject.longField(name: String): Long? {
    val value = this[name] as? JsonPrimitive ?: return null
    return if (value.isString) null else value.longOrNull
}

internal fun safeErrorCode(code: String?): String = code?.takeIf { errorCodePattern.matches(it) } ?: "UNKNOWN"
