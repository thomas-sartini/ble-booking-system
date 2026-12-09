package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

import kotlinx.serialization.json.JsonObject

/** `SYNC`: asks the terminal for its stored receipts. */
internal data object SyncRequest : CommunicationRequest

/** `SYNC_RESULT`: at most three receipts of other users. */
internal data class SyncResponse(val receipts: List<JsonObject>) : CommunicationResponse
