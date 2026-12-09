package ch.hslu.blebooking.mobile.feature.device.model

/**
 * Represents a persisted, user-bound cryptographic device identity registered with the backend.
 */
internal data class DeviceIdentity(
    val userId: Long,
    val deviceId: Long,
    val dkid: String,
    val keyAlias: String
)
