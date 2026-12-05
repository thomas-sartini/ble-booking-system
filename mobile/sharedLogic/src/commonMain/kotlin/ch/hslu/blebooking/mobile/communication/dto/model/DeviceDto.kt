package ch.hslu.blebooking.mobile.communication.dto.model

import kotlinx.serialization.Serializable

@Serializable
internal data class DeviceDto(
    val id: Long,
    val keyId: String,
    val name: String,
    val createdAt: String,
    val revokedAt: String? = null
)
