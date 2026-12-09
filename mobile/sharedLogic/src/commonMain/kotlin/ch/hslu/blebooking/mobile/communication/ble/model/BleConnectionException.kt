package ch.hslu.blebooking.mobile.communication.ble.model

/** Portable connection failure. Never includes peer messages, tickets or key material. */
class BleConnectionException(val reason: BleError, detail: String? = null) : Exception(
    detail ?: "BLE connection failed: ${reason.name}"
)
