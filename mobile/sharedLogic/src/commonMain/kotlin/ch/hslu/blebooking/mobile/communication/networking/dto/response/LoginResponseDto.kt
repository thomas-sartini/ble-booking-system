package ch.hslu.blebooking.mobile.communication.networking.dto.response

import kotlinx.serialization.Serializable

@Serializable
internal data class LoginResponseDto(
    val accessToken: String,
    val refreshToken: String
)
