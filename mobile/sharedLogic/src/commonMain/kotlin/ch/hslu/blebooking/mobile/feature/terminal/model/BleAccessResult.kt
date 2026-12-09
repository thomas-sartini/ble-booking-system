package ch.hslu.blebooking.mobile.feature.terminal.model

/** Public operation outcome; signed payloads and ticket acquisition remain internal to core. */
data class BleAccessResult(val operationId: String, val status: BleAccessStatus)
