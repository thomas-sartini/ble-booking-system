package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.communication.ble.BleSessionManager
import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessStatus
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.ProofAction
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.ProofRequest
import ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model.ProofResponse
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Signs the challenge and sends `PROOF`. Unlike the other steps a missing or unreadable reply is
 * not an error: it means the outcome is unknown, so use [proofOutcome] (not `execute`) to run it.
 * A signing failure or a terminal rejection are still thrown.
 */
internal class Proof(
    override val request: ProofRequest,
    private val sign: suspend (ByteArray) -> ByteArray
) : ProtocolOperation<ProofResponse> {
    override val name = "PROOF"
    override val timeoutMs = 8_000L // The terminal expires the challenge after 10 s.
    override val timeoutError = BleError.TIMEOUT
    override val rejectionError: BleError? = null

    override suspend fun buildRequest(): JsonObject {
        val proofString = listOf(
            "BLEBK4", "PROOF", CHANNEL_BINDING, request.challenge.challenge, request.challenge.operationId,
            request.action.name, request.bookingId.toString(), request.terminalId.toString(),
            request.resourceId.toString(), request.ticketId
        ).joinToString("|")
        val signature = sign(proofString.encodeToByteArray())
        if (signature.size != 64) throw BleConnectionException(BleError.INVALID_STATE)
        return buildJsonObject {
            put("t", "PROOF")
            put("op", request.challenge.operationId)
            put("sig", base64.encode(signature))
        }
    }

    override fun parseResponse(reply: JsonObject): ProofResponse {
        when (reply.stringField("t")) {
            "RESULT" -> return ProofResponse.Result(reply)
            "ERROR" -> {
                if (request.action == ProofAction.QUERY) return ProofResponse.NoReply
                val code = reply.stringField("code")
                if (code == "STORAGE_FULL") return ProofResponse.StorageFull
                if (code == "DOOR_OPEN") throw BleConnectionException(BleError.DOOR_OPEN)
                if (code != "STORAGE_ERROR") {
                    throw BleConnectionException(BleError.TERMINAL_REJECTED_PROOF,
                        "Terminal replied to PROOF with ERROR: ${safeErrorCode(code)}")
                }
            }
        }
        return ProofResponse.NoReply
    }

    internal suspend fun runOn(session: BleSessionManager): ProofResponse {
        val raw = withTimeoutOrNull(timeoutMs) {
            val message = buildRequest().toString() // Signing errors are not swallowed.
            try {
                session.sendMessage(message)
                session.receiveMessage()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // The terminal may have committed the operation before the link failed.
            }
        } ?: return ProofResponse.NoReply
        val reply = parseJsonObject(raw) ?: return ProofResponse.NoReply
        return parseResponse(reply)
    }

    private companion object {
        const val CHANNEL_BINDING = "-" // This terminal does not support TLS exporter binding.
        val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    }
}

/**
 * Runs a [Proof] and maps its reply to an access result: [acceptResult] verifies a RESULT,
 * [onStorageFull] synchronises before the same operation is retried, and anything else is unknown.
 */
internal suspend fun BleSessionManager.proofOutcome(
    proof: Proof,
    acceptResult: suspend (JsonObject) -> BleAccessResult,
    onStorageFull: suspend () -> Unit = {}
): BleAccessResult {
    val operationId = proof.request.challenge.operationId
    return when (val reply = proof.runOn(this)) {
        is ProofResponse.Result -> acceptResult(reply.message)
        ProofResponse.StorageFull -> {
            onStorageFull()
            BleAccessResult(operationId, BleAccessStatus.RETRYABLE)
        }
        ProofResponse.NoReply -> BleAccessResult(operationId, BleAccessStatus.OUTCOME_UNKNOWN)
    }
}
