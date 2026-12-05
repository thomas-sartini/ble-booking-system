package ch.hslu.blebooking.mobile.crypto

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeviceKeyEncodingTest {

    @Test
    fun sha256MatchesNistVectorForAbc() {
        val digest = DeviceKeyEncoding.sha256("abc".encodeToByteArray())
        val hex = digest.joinToString("") { byte ->
            val v = byte.toInt() and 0xFF
            v.toString(16).padStart(2, '0')
        }
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hex
        )
    }

    @Test
    fun computesDkidAndB64uMatchingProtocolTestVectors() {
        // From docs/api/ble-test-vectors.json -> keys.device
        val publicHex = "048c61cf7724645142725b7751c668b51d4df173d4349eefdd0088a2eb67eb2f" +
            "6188e881edb0363b92ba11b73ec05724ac9115a5acfb95b67d3334f1f0afccc7e0"
        val publicBytes = hexToBytes(publicHex)

        val b64u = DeviceKeyEncoding.encodeBase64UrlNoPadding(publicBytes)
        val dkid = DeviceKeyEncoding.computeDkid(publicBytes)

        assertEquals(
            "BIxhz3ckZFFCclt3UcZotR1N8XPUNJ7v3QCIoutn6y9hiOiB7bA2O5K6Ebc-wFckrJEVpaz7lbZ9MzTx8K_Mx-A",
            b64u
        )
        assertEquals(87, b64u.length)
        assertEquals("6eKELOPC1xF8xKNJWprDIQ", dkid)
        assertEquals(22, dkid.length)
    }

    @Test
    fun validatesSec1PublicKeyFormatOnly() {
        // Coordinate validity belongs to DeviceKeyProvider; encoding checks only size and prefix.
        val formatted = ByteArray(65).apply {
            this[0] = 0x04
        }
        DeviceKeyEncoding.validateSec1PublicKey(formatted)

        val wrongPrefix = formatted.copyOf().apply { this[0] = 0x02 }
        val tooShort = formatted.copyOf(64)
        val tooLong = formatted.copyOf(66)

        for (bad in listOf(byteArrayOf(), wrongPrefix, tooShort, tooLong)) {
            val ex = assertFailsWith<MobileCoreException> {
                DeviceKeyEncoding.validateSec1PublicKey(bad)
            }
            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, ex.code)
        }
    }

    @Test
    fun validatesRawSignatureFormatOnly() {
        // Scalar validity belongs to DeviceKeyProvider; encoding checks only the raw byte count.
        DeviceKeyEncoding.validateRawSignature(ByteArray(64))
        DeviceKeyEncoding.validateRawSignature(ByteArray(64) { 0xFF.toByte() })

        for (bad in listOf(byteArrayOf(), ByteArray(63), ByteArray(65))) {
            val ex = assertFailsWith<MobileCoreException> {
                DeviceKeyEncoding.validateRawSignature(bad)
            }
            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, ex.code)
        }
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { idx ->
            hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
}
