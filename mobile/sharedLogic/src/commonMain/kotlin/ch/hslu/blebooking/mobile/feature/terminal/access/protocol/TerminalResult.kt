package ch.hslu.blebooking.mobile.feature.terminal.access.protocol

import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingAction
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore

import ch.hslu.blebooking.mobile.feature.terminal.crypto.SignedPayloadDecoder
import ch.hslu.blebooking.mobile.feature.terminal.crypto.TerminalSignatureVerifier
import ch.hslu.blebooking.mobile.feature.terminal.ticket.CheckInAttempt
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Verifies a CHECK_IN receipt against the pinned terminal key before local success. */
internal object TerminalResult {
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
    private val verifier = TerminalSignatureVerifier()

    fun verifyOwn(result: JsonObject, attempt: CheckInAttempt, op: String): JsonObject? = verify(
        result, op, attempt.bookingId, attempt.terminalId, attempt.resourceId,
        attempt.identity.dkid, attempt.terminalPublicKey, "CHECK_IN", attempt.ticketId)

    fun verifyCheckOut(result: JsonObject, pending: PendingProofStore.Pending): JsonObject? = verify(
        result, pending.op, pending.bookingId, pending.terminalId, pending.resourceId,
        pending.dkid, pending.terminalPublicKey, "CHECK_OUT", "-")

    fun verifyRecovered(result: JsonObject, pending: PendingProofStore.Pending): JsonObject? = verify(
        result, pending.op, pending.bookingId, pending.terminalId, pending.resourceId,
        pending.dkid, pending.terminalPublicKey, pending.action.name,
        if (pending.action == PendingAction.CHECK_OUT) "-" else null)

    fun verifyCourier(receipt: JsonObject, terminalId: Long, resourceId: Long,
                      publicKey: String): Boolean {
        return runCatching {
        if (receipt.keys != setOf("v", "tid", "rid", "en", "op", "act", "bid",
                "dkid", "jti", "ts", "tq", "sig")) return false
        if (receipt.number("v") != 1L || receipt.number("tid") != terminalId ||
            receipt.number("rid") != resourceId || receipt.number("en") <= 0L ||
            receipt.number("bid") <= 0L || receipt.number("ts") < 0L ||
            receipt.string("act") !in setOf("CHECK_IN", "CHECK_OUT", "AUTO_END") ||
            receipt.string("tq") !in setOf("T", "U")) return false
        val text = receipt.string("sig")
        val signature = base64.decode(text)
        if (signature.size != 64 || base64.encode(signature) != text) return false
        val fields = listOf("BLEBK1", "RCPT", receipt.number("tid").toString(),
            receipt.number("rid").toString(), receipt.number("en").toString(),
            receipt.string("op"), receipt.string("act"), receipt.number("bid").toString(),
            receipt.string("dkid"), receipt.string("jti"), receipt.number("ts").toString(),
            receipt.string("tq"))
        verifier.verify(SignedPayloadDecoder.publicKey(publicKey),
            fields.joinToString("|").encodeToByteArray(), signature)
        }.getOrDefault(false)
    }

    private fun verify(result: JsonObject, op: String, bookingId: Long, terminalId: Long,
                       resourceId: Long, dkid: String, publicKey: String,
                       action: String, expectedJti: String?): JsonObject? {
        return runCatching {
        if (result.keys != setOf("t", "receipt") || result.string("t") != "RESULT") return null
        val receipt = result["receipt"] as? JsonObject ?: return null
        if (receipt.keys != setOf("v", "tid", "rid", "en", "op", "act", "bid",
                "dkid", "jti", "ts", "tq", "sig")) return null
        if (receipt.number("v") != 1L || receipt.number("tid") != terminalId ||
            receipt.number("rid") != resourceId || receipt.number("en") <= 0L ||
            receipt.number("bid") != bookingId || receipt.number("ts") < 0L ||
            receipt.string("op") != op || receipt.string("act") != action ||
            receipt.string("dkid") != dkid ||
            (expectedJti != null && receipt.string("jti") != expectedJti) ||
            receipt.string("tq") !in setOf("T", "U")) return null
        val signatureText = receipt.string("sig")
        val signature = base64.decode(signatureText)
        if (signature.size != 64 || base64.encode(signature) != signatureText) return null
        val fields = listOf("BLEBK1", "RCPT", receipt.number("tid").toString(),
            receipt.number("rid").toString(), receipt.number("en").toString(),
            receipt.string("op"), receipt.string("act"), receipt.number("bid").toString(),
            receipt.string("dkid"), receipt.string("jti"), receipt.number("ts").toString(),
            receipt.string("tq"))
        val key = SignedPayloadDecoder.publicKey(publicKey)
        if (!verifier.verify(key, fields.joinToString("|").encodeToByteArray(), signature)) return null
        receipt
        }.getOrNull()
    }

    private fun JsonObject.string(name: String): String = (this[name] as JsonPrimitive).let {
        require(it.isString)
        it.content
    }
    private fun JsonObject.number(name: String): Long = (this[name] as JsonPrimitive).let {
        require(!it.isString)
        requireNotNull(it.longOrNull)
    }
}
