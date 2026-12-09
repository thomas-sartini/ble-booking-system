package ch.hslu.blebooking.mobile.communication.networking.dto.request

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
internal data class ReceiptUploadRequestDto(val receipts: List<JsonObject>)
