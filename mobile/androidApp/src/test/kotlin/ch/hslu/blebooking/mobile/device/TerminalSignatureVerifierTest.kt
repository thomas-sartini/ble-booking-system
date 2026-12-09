package ch.hslu.blebooking.mobile.device

import ch.hslu.blebooking.mobile.feature.terminal.crypto.TerminalSignatureVerifier
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSignatureVerifierTest {
    @Test fun verifiesSharedTerminalReceiptAndRejectsTampering() {
        val vectors = Json.parseToJsonElement(
            File(checkNotNull(System.getProperty("ble.testVectors"))).readText()
        ).jsonObject
        val terminal = vectors.getValue("keys").jsonObject.getValue("terminal").jsonObject
        val receipt = vectors.getValue("receipt").jsonObject
        val key = Base64.getUrlDecoder().decode(terminal.getValue("public_b64u").jsonPrimitive.content)
        val message = receipt.getValue("string").jsonPrimitive.content.encodeToByteArray()
        val signature = Base64.getUrlDecoder().decode(
            receipt.getValue("json").jsonObject.getValue("sig").jsonPrimitive.content
        )
        val verifier = TerminalSignatureVerifier()
        assertTrue(verifier.verify(key, message, signature))
        assertFalse(verifier.verify(key, message + 0.toByte(), signature))
    }
}
