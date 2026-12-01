package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.communication.dto.model.DeviceDto
import ch.hslu.blebooking.mobile.communication.dto.request.RegisterDeviceRequestDto
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.model.RegisteredDevice
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.time.Instant

internal class DeviceService(
    private val apiClient: ApiClient
) {
    suspend fun getDevices(): List<RegisteredDevice> =
        when (val result = apiClient.getDevices()) {
            is ApiResult.Success -> result.data.map { it.toRegisteredDevice() }
            is ApiResult.Error -> throw result.toMobileCoreException()
        }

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
