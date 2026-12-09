package ch.hslu.blebooking.mobile.communication.networking.dto.response

import kotlinx.serialization.Serializable

@Serializable
internal data class ReceiptUploadResponseDto(
    val results: List<ReceiptUploadResultDto>,
    val terminalUpdates: List<String>
)

@Serializable
internal data class ReceiptUploadResultDto(
    val tid: Long? = null,
    val en: Long? = null,
    val status: String,
    val reason: String? = null
)
