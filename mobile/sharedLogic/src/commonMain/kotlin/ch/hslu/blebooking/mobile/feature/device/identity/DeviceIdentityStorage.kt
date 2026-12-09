package ch.hslu.blebooking.mobile.feature.device.identity

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
private data class StoredDeviceIdentityPayload(
    val deviceId: Long,
    val dkid: String,
    val keyAlias: String
)

/**
 * Stores per-user device identity metadata (`deviceId`, `dkid`, key reference) in [SecureStorage].
 * Entries are isolated by `userId` and preserved across session logout.
 */
internal class DeviceIdentityStorage(
    private val secureStorage: SecureStorage
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun get(userId: Long): DeviceIdentity? {
        val raw = try {
            secureStorage.get(storageKey(userId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.STORAGE_ERROR,
                message = "Failed to read device identity from secure storage",
                cause = e
            )
        } ?: return null

        return try {
            val payload = json.decodeFromString<StoredDeviceIdentityPayload>(raw)
            if (payload.deviceId <= 0 || !DKID_PATTERN.matches(payload.dkid) ||
                payload.keyAlias != DeviceKeyProvider.aliasForUser(userId)
            ) {
                null
            } else {
                DeviceIdentity(
                    userId = userId,
                    deviceId = payload.deviceId,
                    dkid = payload.dkid,
                    keyAlias = payload.keyAlias
                )
            }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun save(identity: DeviceIdentity) {
        val payload = StoredDeviceIdentityPayload(
            deviceId = identity.deviceId,
            dkid = identity.dkid,
            keyAlias = identity.keyAlias
        )
        val encoded = json.encodeToString(payload)
        try {
            secureStorage.save(storageKey(identity.userId), encoded)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.STORAGE_ERROR,
                message = "Failed to save device identity to secure storage",
                cause = e
            )
        }
    }

    fun clear(userId: Long) {
        try {
            secureStorage.remove(storageKey(userId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.STORAGE_ERROR,
                message = "Failed to remove device identity from secure storage",
                cause = e
            )
        }
    }

    private fun storageKey(userId: Long): String = "$KEY_PREFIX$userId"

    private companion object {
        private const val KEY_PREFIX = "device_identity_"
        private val DKID_PATTERN = Regex("^[A-Za-z0-9_-]{22}$")
    }
}
