package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

/** The result returned by a terminal after applying its backend-signed UPDATE. */
internal enum class BleTerminalUpdateStatus { APPLIED, IGNORED }

/** `UPDATE`: the backend-signed update for the terminal. */
internal data class UpdateRequest(val signedUpdate: String) : CommunicationRequest

/** `UPDATE_RESULT`. */
internal data class UpdateResponse(val status: BleTerminalUpdateStatus) : CommunicationResponse
