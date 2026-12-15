package ch.hslu.blebooking.mobile.feature.device.keys

import ch.hslu.blebooking.mobile.feature.device.identity.DeviceIdentityStorage

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.crypto.KeyPairPresence
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns local user-bound keys, their encoding, persisted identity references and signing.
 * Has no backend or application-service dependency. The application service decides when
 * registration or key replacement is needed; this manager performs the local operations.
 * All operations are serialized within this instance and never expose private key bytes.
 */
internal class DeviceKeyManager(
    private val deviceKeyProvider: DeviceKeyProvider,
    private val identityStorage: DeviceIdentityStorage
) {
    private val mutex = Mutex()

    /**
     * Reads the user's usable public key and derives its identifier and transport encoding.
     * Deletes an invalid local key; a missing/invalid key returns null without generating one.
     * Temporary provider failures are propagated and do not delete the key.
     *
     * @param userId ID of the user whose local key should be inspected.
     * @return Public key information, or null if a new key must be generated.
     * @throws MobileCoreException With DEVICE_KEY_ERROR if a provider operation fails.
     * @throws CancellationException If cancelled while waiting for the mutex or using the provider.
     */
    suspend fun getPublicKey(userId: Long): DevicePublicKey? = mutex.withLock {
        readLocalKeyIfUsable(DeviceKeyProvider.aliasForUser(userId))
    }

    /**
     * Creates a fresh non-exportable key pair, replacing any existing pair for this user.
     * Removes the previous identity metadata after successful key deletion. No backend call
     * is made: the service must register the returned public key and then call [saveIdentity].
     *
     * @param userId ID of the user who will own the new key pair.
     * @return The new public key's identifier and base64url encoding, never the private key.
     * @throws MobileCoreException With DEVICE_KEY_ERROR on key failure, or STORAGE_ERROR if
     * previous metadata cannot be cleared. Partial progress can be inspected with [getPublicKey].
     * @throws CancellationException If cancelled while waiting for the mutex or accessing storage/keys.
     */
    suspend fun generateKeyPair(userId: Long): DevicePublicKey = mutex.withLock {
        val alias = DeviceKeyProvider.aliasForUser(userId)
        val presence = safeProviderCall("Failed to check device key availability") {
            deviceKeyProvider.hasKeyPair(alias)
        }
        if (presence == KeyPairPresence.PRESENT) {
            safeDeleteKey(alias)
        }
        identityStorage.clear(userId)
        safeProviderCall("Failed to generate device key pair") { deviceKeyProvider.generateKeyPair(alias) }
        readLocalKeyRequired(alias)
    }

    /**
     * Saves registration metadata only if the supplied key ID matches the current local key.
     * Derives the user-bound alias internally and avoids rewriting unchanged metadata.
     * This does not verify backend status; the service must first validate the registration.
     *
     * @param userId ID of the authenticated user who owns the local key and registration.
     * @param deviceId Positive device ID returned by the backend.
     * @param dkid Key ID returned by the backend for that registration.
     * @return The persisted identity, ready for subsequent local checks and signing.
     * @throws MobileCoreException With DEVICE_KEY_ERROR for a missing/changed key or invalid ID,
     * or STORAGE_ERROR if metadata cannot be read or saved.
     * @throws CancellationException If cancelled while waiting for the mutex or accessing storage/keys.
     */
    suspend fun saveIdentity(userId: Long, deviceId: Long, dkid: String): DeviceIdentity = mutex.withLock {
        val alias = DeviceKeyProvider.aliasForUser(userId)
        if (deviceId <= 0 || readLocalKeyRequired(alias).dkid != dkid) {
            throw MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR, "Registration does not match the local key")
        }
        val identity = DeviceIdentity(userId, deviceId, dkid, alias)
        if (identityStorage.get(userId) != identity) {
            identityStorage.save(identity)
        }
        identity
    }

    /**
     * Returns saved identity metadata only if it still matches the user's local key.
     * Checks the alias, key availability and public-key identifier. A missing or changed key
     * removes stale metadata and returns null, without deleting the key. No backend call is made;
     * a non-null result does not establish that the backend registration is still active.
     *
     * @param userId ID of the user whose identity should be read.
     * @return Matching identity, or null for absent/invalid metadata or a missing/changed key.
     * @throws MobileCoreException With STORAGE_ERROR on metadata failure or DEVICE_KEY_ERROR
     * if the provider/public key is invalid or unavailable; these failures are not returned as null.
     * @throws CancellationException If cancelled while waiting for the mutex or accessing storage/keys.
     */
    suspend fun getStoredIdentity(userId: Long): DeviceIdentity? = mutex.withLock {
        readStoredIdentity(userId)
    }

    /**
     * Signs raw payload bytes with the user's non-exportable device key using SHA-256/ECDSA P-256.
     * Verifies that stored metadata still matches the local key and validates the returned
     * signature's length. Cryptographic validity is the native provider's responsibility.
     * Missing/changed keys invalidate stale metadata.
     * Requires an identity previously saved by [saveIdentity]. Does not create keys, register
     * devices, check revocation, select the authenticated user or construct BLE payloads.
     *
     * @param userId ID of the authenticated user whose registered local key should sign.
     * @param data Raw payload bytes; the native provider applies SHA-256 during signing.
     * @return A 64-byte raw signature: 32-byte big-endian r followed by 32-byte big-endian s.
     * @throws MobileCoreException With DEVICE_KEY_ERROR for a missing identity, key failure or
     * malformed signature, or STORAGE_ERROR if metadata cannot be read or removed.
     * @throws CancellationException If cancelled while waiting for the mutex or accessing storage/keys.
     */
    suspend fun sign(userId: Long, data: ByteArray): ByteArray = mutex.withLock {
        val stored = readStoredIdentity(userId)
            ?: throw MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR, "No registered device identity for user")
        val signature = safeProviderCall("Failed to sign payload with device key") {
            deviceKeyProvider.sign(stored.keyAlias, data)
        }
        DeviceKeyEncoding.validateRawSignature(signature)
        signature
    }

    private fun readStoredIdentity(userId: Long): DeviceIdentity? {
        val alias = DeviceKeyProvider.aliasForUser(userId)
        val stored = identityStorage.get(userId)?.takeIf { it.keyAlias == alias } ?: return null
        val presence = safeProviderCall("Failed to verify local device key") {
            deviceKeyProvider.hasKeyPair(alias)
        }
        if (presence == KeyPairPresence.ABSENT || readLocalKeyRequired(alias).dkid != stored.dkid) {
            identityStorage.clear(userId)
            return null
        }
        return stored
    }

    private fun readLocalKeyIfUsable(alias: String): DevicePublicKey? {
        val presence = safeProviderCall("Failed to check device key availability") {
            deviceKeyProvider.hasKeyPair(alias)
        }
        if (presence == KeyPairPresence.ABSENT) return null

        return try {
            readLocalKeyRequired(alias)
        } catch (e: MobileCoreException) {
            val providerError = e.cause as? DeviceKeyException
            val invalidKey = e.code == MobileCoreErrorCode.DEVICE_KEY_ERROR &&
                (e.cause == null || providerError?.reason == DeviceKeyErrorReason.INVALID_KEY)
            if (invalidKey) {
                safeDeleteKey(alias)
                null
            } else if (providerError?.reason == DeviceKeyErrorReason.KEY_NOT_FOUND) {
                null
            } else {
                // A temporary provider failure must not destroy an existing identity.
                throw e
            }
        }
    }

    private fun readLocalKeyRequired(alias: String): DevicePublicKey {
        val publicKeyBytes = safeProviderCall("Failed to read device public key") {
            deviceKeyProvider.getPublicKey(alias)
        }
        val dkid = DeviceKeyEncoding.computeDkid(publicKeyBytes)
        val publicKeyB64u = DeviceKeyEncoding.encodeBase64UrlNoPadding(publicKeyBytes)
        return DevicePublicKey(dkid = dkid, publicKeyB64u = publicKeyB64u)
    }

    private fun safeDeleteKey(alias: String) {
        safeProviderCall("Failed to delete device key pair") {
            deviceKeyProvider.deleteKeyPair(alias)
        }
    }

    private inline fun <T> safeProviderCall(fallbackMessage: String, block: () -> T): T {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: MobileCoreException) {
            throw e
        } catch (e: DeviceKeyException) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.DEVICE_KEY_ERROR,
                message = e.message?.takeIf { it.isNotBlank() } ?: reasonMessage(e.reason, fallbackMessage),
                cause = e
            )
        } catch (e: Exception) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.DEVICE_KEY_ERROR,
                message = fallbackMessage,
                cause = e
            )
        }
    }

    private fun reasonMessage(reason: DeviceKeyErrorReason, fallback: String): String = when (reason) {
        DeviceKeyErrorReason.KEY_NOT_FOUND -> "Device key pair not found"
        DeviceKeyErrorReason.KEY_GENERATION_FAILED -> "Failed to generate device key pair"
        DeviceKeyErrorReason.INVALID_KEY -> "Invalid device key format"
        DeviceKeyErrorReason.SIGNING_FAILED -> "Device key signing failed"
        DeviceKeyErrorReason.DELETION_FAILED -> "Failed to delete device key pair"
        DeviceKeyErrorReason.HARDWARE_UNAVAILABLE -> "Device key hardware is unavailable"
        DeviceKeyErrorReason.UNKNOWN -> fallback
    }

}
