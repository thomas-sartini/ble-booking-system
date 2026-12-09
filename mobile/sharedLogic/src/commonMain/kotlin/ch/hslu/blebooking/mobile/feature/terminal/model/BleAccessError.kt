package ch.hslu.blebooking.mobile.feature.terminal.model

/** Configuration/scaffold failures; transport and protocol error mapping will be added with the flow. */
enum class BleAccessError {
    NOT_CONFIGURED,
    NOT_IMPLEMENTED,
    PENDING_OPERATION,
    DEVICE_REVOKED,
    BOOKING_NOT_ACTIVE,
    OUTSIDE_CHECKIN_WINDOW,
    NO_TERMINAL,
    INVALID_TICKET_RESPONSE,
    TICKET_EXPIRED
}
