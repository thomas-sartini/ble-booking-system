package ch.hslu.blebooking.mobile.feature.device

import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class DeviceKeyEncodingTest {
    private fun publicKey(prefix: Int = 4, size: Int = 65, fill: Int = 1) =
        ByteArray(size) { fill.toByte() }.also { it[0] = prefix.toByte() }

    private fun assertDeviceKeyError(block: () -> Unit) {
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> { block() }.code)
    }

    @Test
    fun acceptsOnlyUncompressedSec1PublicKeys() {
        DeviceKeyEncoding.validateSec1PublicKey(publicKey())

        assertDeviceKeyError { DeviceKeyEncoding.validateSec1PublicKey(publicKey(prefix = 2)) }
        assertDeviceKeyError { DeviceKeyEncoding.validateSec1PublicKey(publicKey(size = 33)) }
    }

    @Test
    fun acceptsOnlyRawSignaturesOf64Bytes() {
        DeviceKeyEncoding.validateRawSignature(ByteArray(64))

        assertDeviceKeyError { DeviceKeyEncoding.validateRawSignature(ByteArray(70)) }
    }

    @Test
    fun encodesBase64UrlWithoutPadding() {
        assertEquals("-_8", DeviceKeyEncoding.encodeBase64UrlNoPadding(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
    }

    @Test
    fun dkidIsStableAndDependsOnTheKey() {
        val dkid = DeviceKeyEncoding.computeDkid(publicKey(fill = 1))

        assertEquals(dkid, DeviceKeyEncoding.computeDkid(publicKey(fill = 1)))
        assertNotEquals(dkid, DeviceKeyEncoding.computeDkid(publicKey(fill = 2)))
        // 16 bytes of SHA-256 encode to 22 Base64Url characters.
        assertEquals(22, dkid.length)
    }

    @Test
    fun dkidRejectsInvalidPublicKey() {
        assertDeviceKeyError { DeviceKeyEncoding.computeDkid(publicKey(size = 10)) }
    }
}
