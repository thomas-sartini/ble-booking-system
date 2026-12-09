package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

/** `HELLO`: identification. The expected IDs are what the `HELLO_ACK` must confirm. */
internal data class HelloRequest(
    val expectedTerminalId: Long,
    val expectedResourceId: Long
) : CommunicationRequest

/** `HELLO_ACK`: the terminal and resource the terminal identified itself as. */
internal data class HelloResponse(val terminalId: Long, val resourceId: Long) : CommunicationResponse
