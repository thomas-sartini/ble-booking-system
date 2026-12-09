package ch.hslu.blebooking.mobile.feature.terminal.access.protocol.model

/** A message the app sends to the terminal. Every protocol request implements this. */
internal sealed interface CommunicationRequest

/** A message the terminal answers with. Every protocol response implements this. */
internal sealed interface CommunicationResponse
