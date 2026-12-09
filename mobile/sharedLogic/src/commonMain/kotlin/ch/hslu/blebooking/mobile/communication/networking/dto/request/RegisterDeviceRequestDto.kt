package ch.hslu.blebooking.mobile.communication.networking.dto.request

import kotlinx.serialization.Serializable

@Serializable
internal data class RegisterDeviceRequestDto(
    val name: String,
    val publicKey: String
)
