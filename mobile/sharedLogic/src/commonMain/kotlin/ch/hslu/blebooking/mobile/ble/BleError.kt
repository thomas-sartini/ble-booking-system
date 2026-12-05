package ch.hslu.blebooking.mobile.ble

/** Portable native transport errors; never embed tickets, keys or payloads in diagnostics. */
enum class BleError {
    UNAVAILABLE,
    PERMISSION_DENIED,
    DEVICE_NOT_FOUND,
    CONNECTION_FAILED,
    SERVICE_NOT_FOUND,
    NOTIFICATION_SETUP_FAILED,
    WRITE_FAILED,
    DISCONNECTED
}
