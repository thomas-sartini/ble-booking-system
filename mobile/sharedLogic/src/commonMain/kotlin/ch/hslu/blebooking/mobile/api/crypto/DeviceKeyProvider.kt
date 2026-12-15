package ch.hslu.blebooking.mobile.api.crypto

import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyException

/** Whether the platform has a usable signing key pair for the requested alias. */
enum class KeyPairPresence {
    PRESENT,
    ABSENT
}

/**
 * Platform-independent contract for managing user-bound, non-exportable ECDSA P-256
 * device identity keys (Android Keystore / iOS Secure Enclave).
 *
 * Contract requirements (BLE Access Protocol v1):
 * - Keys are bound per user using aliases prefixed with [KEY_ALIAS_PREFIX] (`blebk_device_<userId>`).
 * - Algorithm: ECDSA on curve NIST P-256 (`secp256r1`), SHA-256 digest, signing purpose only.
 * - Private keys MUST remain non-exportable inside platform secure hardware when available
 *   and MUST NOT require biometric or user authentication prompts in v1.
 * - Public keys returned by [getPublicKey] MUST be SEC1 uncompressed format:
 *   65 bytes (`0x04 || X (32B) || Y (32B)`).
 * - Signatures returned by [sign] MUST be raw ECDSA `(r || s)` format:
 *   64 bytes (`r (32B) || s (32B)`). Platform ASN.1 DER signatures MUST be converted.
 * - Implementations MUST NEVER expose private key material or sensitive payloads in errors or logs.
 */
interface DeviceKeyProvider {

    /**
     * Generates and persists a new non-exportable ECDSA P-256 signing key pair under [alias].
     * Replaces any existing key pair for [alias] if supported, or fails with [DeviceKeyException].
     *
     * @param alias User-bound key alias (e.g. `blebk_device_<userId>`).
     * @throws DeviceKeyException If key generation fails or key hardware is unavailable.
     */
    @Throws(Exception::class)
    fun generateKeyPair(alias: String)

    /**
     * Checks whether a usable ECDSA P-256 signing key pair exists for [alias].
     *
     * @param alias User-bound key alias.
     * @return [KeyPairPresence.PRESENT] if a usable key pair exists, or [KeyPairPresence.ABSENT].
     * @throws DeviceKeyException If the platform keystore cannot be queried.
     */
    @Throws(Exception::class)
    fun hasKeyPair(alias: String): KeyPairPresence

    /**
     * Retrieves the public key for [alias] encoded in SEC1 uncompressed format (65 bytes:
     * `0x04 || X (32 bytes) || Y (32 bytes)`).
     *
     * @param alias User-bound key alias.
     * @return 65-byte SEC1 uncompressed EC P-256 public key.
     * @throws DeviceKeyException With [DeviceKeyErrorReason.KEY_NOT_FOUND] if absent,
     * or [DeviceKeyErrorReason.INVALID_KEY] / [DeviceKeyErrorReason.HARDWARE_UNAVAILABLE] on failure.
     */
    @Throws(Exception::class)
    fun getPublicKey(alias: String): ByteArray

    /**
     * Signs [data] using the non-exportable ECDSA P-256 private key stored under [alias]
     * with SHA-256, returning the raw 64-byte `(r || s)` signature.
     *
     * @param alias User-bound key alias.
     * @param data Raw payload bytes to sign (e.g. UTF-8 signing string bytes).
     * @return 64-byte raw ECDSA signature (`r (32 bytes) || s (32 bytes)`).
     * @throws DeviceKeyException With [DeviceKeyErrorReason.KEY_NOT_FOUND] if absent,
     * or [DeviceKeyErrorReason.SIGNING_FAILED] / [DeviceKeyErrorReason.HARDWARE_UNAVAILABLE] on failure.
     */
    @Throws(Exception::class)
    fun sign(alias: String, data: ByteArray): ByteArray

    /**
     * Deletes the key pair associated with [alias] from platform key storage.
     * Implementations SHOULD treat deleting a non-existent alias as a no-op.
     *
     * @param alias User-bound key alias.
     * @throws DeviceKeyException If deletion fails due to a platform keystore error.
     */
    @Throws(Exception::class)
    fun deleteKeyPair(alias: String)

    companion object {
        const val KEY_ALIAS_PREFIX: String = "blebk_device_"
        const val PUBLIC_KEY_SEC1_SIZE: Int = 65
        const val PUBLIC_KEY_UNCOMPRESSED_PREFIX: Byte = 0x04
        const val COORDINATE_SIZE: Int = 32
        const val RAW_SIGNATURE_SIZE: Int = 64
        const val SIGNATURE_COMPONENT_SIZE: Int = 32

        /** Returns the platform key alias reserved for [userId]. */
        fun aliasForUser(userId: Long): String = "$KEY_ALIAS_PREFIX$userId"
    }
}
