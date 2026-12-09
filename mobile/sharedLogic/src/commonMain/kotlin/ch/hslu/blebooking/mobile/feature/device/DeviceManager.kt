package ch.hslu.blebooking.mobile.feature.device

import ch.hslu.blebooking.mobile.communication.networking.dto.entity.DeviceDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.RegisterDeviceRequestDto
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyManager
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.device.model.RegisteredDevice
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coordinates device registration and backend communication, delegating local key work to the manager. */
internal class DeviceManager(
    private val apiClient: ApiClient,
    private val keyManager: DeviceKeyManager,
    private val deviceName: String
) {
    private val mutex = Mutex()

    /** Uses T-082 identity without silently rotating/re-registering a revoked device at check-in. */
    suspend fun requireRegisteredIdentity(userId: Long): DeviceIdentity =
        keyManager.getStoredIdentity(userId)
            ?: throw MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR, "No registered device identity")

    suspend fun sign(userId: Long, data: ByteArray): ByteArray = keyManager.sign(userId, data)

    /**
     * Prepares the user's registered device identity using local key operations and backend data.
     * Reuses an active registration. Replaces a revoked key or a previously registered key whose
     * backend entry is missing. An unregistered local key is reused after a failed registration.
     * The manager handles aliases, generation, encoding and matching persisted metadata to keys.
     *
     * @param userId ID of the authenticated user who owns the backend session.
     * @return The persisted identity after successful reuse or registration.
     * @throws MobileCoreException On backend, input validation, storage or key failure. A retry
     * can recover keys/registrations created before a failure; temporary errors do not imply revocation.
     * @throws CancellationException If the operation is cancelled.
     */
    suspend fun ensureDeviceIdentity(userId: Long): DeviceIdentity = mutex.withLock {
        val devices = getDevices()
        var key = keyManager.getPublicKey(userId)
        val stored = keyManager.getStoredIdentity(userId)
        val registered = key?.let { local -> devices.firstOrNull { it.keyId == local.dkid } }

        if (registered != null && !registered.isRevoked) {
            return@withLock keyManager.saveIdentity(userId, registered.id, registered.keyId)
        }

        if (key == null || registered?.isRevoked == true || stored != null) {
            key = keyManager.generateKeyPair(userId)
        }
        val created = registerDevice(deviceName, key.publicKeyB64u)
        if (created.isRevoked) {
            throw MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR, "New device registration is revoked")
        }
        keyManager.saveIdentity(userId, created.id, created.keyId)
    }

    /**
     * Fetches and maps the authenticated user's active and revoked devices from the backend.
     * @return Registered devices; an empty list if none exist.
     * @throws MobileCoreException If the request fails or the response is malformed.
     * @throws CancellationException If the request is cancelled.
     */
    suspend fun getDevices(): List<RegisteredDevice> =
        when (val result = apiClient.getDevices()) {
            is ApiResult.Success -> result.data.map { it.toRegisteredDevice() }
            is ApiResult.Error -> throw result.toMobileCoreException()
        }

    /**
     * Sends a device registration request using public key material prepared by the manager.
     * @param name Display name, trimmed and validated against the backend's length limit.
     * @param publicKey SEC1 public key in unpadded base64url form; never private key material.
     * @return The backend registration. Local key metadata is not changed by this request alone.
     * @throws MobileCoreException On invalid request fields, backend failure or malformed response.
     * @throws CancellationException If the request is cancelled.
     */
    suspend fun registerDevice(name: String, publicKey: String): RegisteredDevice {
        val normalizedName = name.trim()
        if (normalizedName.isEmpty() || normalizedName.length > MAX_DEVICE_NAME_LENGTH) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.VALIDATION_ERROR,
                message = "Device name must be between 1 and $MAX_DEVICE_NAME_LENGTH characters"
            )
        }
        if (publicKey.length != SEC1_B64U_LENGTH || !B64U_REGEX.matches(publicKey)) {
            throw MobileCoreException(
                code = MobileCoreErrorCode.VALIDATION_ERROR,
                message = "Invalid SEC1 base64url public key format"
            )
        }

        val request = RegisterDeviceRequestDto(
            name = normalizedName,
            publicKey = publicKey
        )
        return when (val result = apiClient.registerDevice(request)) {
            is ApiResult.Success -> result.data.toRegisteredDevice()
            is ApiResult.Error -> throw result.toMobileCoreException()
        }
    }

    private fun DeviceDto.toRegisteredDevice(): RegisteredDevice = try {
        require(id > 0) { "Invalid device ID" }
        require(keyId.isNotBlank()) { "Blank keyId" }
        require(name.isNotBlank()) { "Blank device name" }
        RegisteredDevice(
            id = id,
            keyId = keyId,
            name = name,
            createdAt = Instant.parse(createdAt),
            revokedAt = revokedAt?.let { Instant.parse(it) }
        )
    } catch (e: IllegalArgumentException) {
        throw MobileCoreException(
            code = MobileCoreErrorCode.UNKNOWN_ERROR,
            message = "Invalid device response",
            cause = e
        )
    }

    private fun ApiResult.Error.toMobileCoreException(): MobileCoreException {
        val code = when (this) {
            is ApiResult.HttpError -> when (errorCode) {
                "DEVICE_EXISTS" -> MobileCoreErrorCode.DEVICE_EXISTS
                "VALIDATION_ERROR" -> MobileCoreErrorCode.VALIDATION_ERROR
                else -> if (status.value in 500..599) {
                    MobileCoreErrorCode.SERVER_ERROR
                } else {
                    MobileCoreErrorCode.fromHttpStatus(status.value)
                }
            }
            is ApiResult.NetworkError, is ApiResult.Timeout -> MobileCoreErrorCode.NETWORK_ERROR
            is ApiResult.DecodingError, is ApiResult.UnexpectedError -> MobileCoreErrorCode.UNKNOWN_ERROR
        }
        return MobileCoreException(
            code = code,
            message = message.ifBlank { code.message },
            cause = cause
        )
    }

    private companion object {
        private const val MAX_DEVICE_NAME_LENGTH = 64
        private const val SEC1_B64U_LENGTH = 87
        private val B64U_REGEX = Regex("^[A-Za-z0-9_-]+$")
    }
}
