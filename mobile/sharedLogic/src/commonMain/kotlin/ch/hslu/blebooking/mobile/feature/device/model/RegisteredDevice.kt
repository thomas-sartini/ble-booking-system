package ch.hslu.blebooking.mobile.feature.device.model

import kotlin.time.Instant

/**
 * Represents a mobile device identity registered with the backend for BLE access.
 */
data class RegisteredDevice(
    val id: Long,
    val keyId: String,
    val name: String,
    val createdAt: Instant,
    val revokedAt: Instant? = null
) {
    val isRevoked: Boolean
        get() = revokedAt != null
}
