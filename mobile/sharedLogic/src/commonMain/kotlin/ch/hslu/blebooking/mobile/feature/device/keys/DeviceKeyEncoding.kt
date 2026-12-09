package ch.hslu.blebooking.mobile.feature.device.keys

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.io.encoding.Base64
import okio.ByteString.Companion.toByteString

/**
 * Converts device keys and signatures into the wire
 * format required by the BLE Booking protocol.
 *
 * Cryptographic validity is the responsibility
 * of DeviceKeyProvider.
 */
internal object DeviceKeyEncoding {

    private const val DKID_HASH_BYTES = 16

    private val base64UrlNoPadding =
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    /**
     * Checks that the public key uses uncompressed SEC1:
     * 0x04 (1 byte) + X (32 bytes) + Y (32 bytes).
     */
    fun validateSec1PublicKey(publicKey: ByteArray) {
        if (
            publicKey.size != DeviceKeyProvider.PUBLIC_KEY_SEC1_SIZE ||
            publicKey.first() != DeviceKeyProvider.PUBLIC_KEY_UNCOMPRESSED_PREFIX
        ) {
            invalid("Invalid public key format")
        }
    }

    /**
     * Checks that the signature uses raw ECDSA format:
     * r (32 bytes) + s (32 bytes).
     */
    fun validateRawSignature(signature: ByteArray) {
        if (signature.size != DeviceKeyProvider.RAW_SIGNATURE_SIZE) {
            invalid("Invalid signature size")
        }
    }

    /**
     * Converts binary data to URL-safe Base64
     * without trailing padding characters.
     */
    fun encodeBase64UrlNoPadding(bytes: ByteArray): String =
        base64UrlNoPadding.encode(bytes)

    /**
     * Derives the device key identifier from the public key:
     * Base64Url(first 16 bytes of SHA-256(publicKey)).
     */
    fun computeDkid(publicKeySec1: ByteArray): String {
        validateSec1PublicKey(publicKeySec1)

        val publicKeyHash = sha256(publicKeySec1)
        val truncatedHash = publicKeyHash.copyOf(DKID_HASH_BYTES)

        return encodeBase64UrlNoPadding(truncatedHash)
    }

    internal fun sha256(input: ByteArray): ByteArray =
        input.toByteString().sha256().toByteArray()

    private fun invalid(message: String): Nothing =
        throw MobileCoreException(
            code = MobileCoreErrorCode.DEVICE_KEY_ERROR,
            message = message
        )
}
