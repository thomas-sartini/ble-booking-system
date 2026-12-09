package ch.hslu.blebooking.mobile.feature.device.model

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider

/**
 * Secret-free exception thrown by [DeviceKeyProvider] implementations when a key operation fails.
 */
class DeviceKeyException(
    val reason: DeviceKeyErrorReason,
    message: String? = null,
    cause: Throwable? = null
) : Exception(message, cause)
