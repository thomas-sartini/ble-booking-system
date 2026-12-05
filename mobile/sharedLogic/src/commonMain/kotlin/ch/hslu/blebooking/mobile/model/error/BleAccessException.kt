package ch.hslu.blebooking.mobile.model.error

class BleAccessException(val reason: BleAccessError) : Exception(
    when (reason) {
        BleAccessError.NOT_CONFIGURED -> "Native BLE transport is not configured"
        BleAccessError.NOT_IMPLEMENTED -> "Secure BLE access flow is not implemented yet"
        BleAccessError.DEVICE_REVOKED -> "Device registration is no longer active"
        BleAccessError.BOOKING_NOT_ACTIVE -> "Booking is not available for check-in"
        BleAccessError.OUTSIDE_CHECKIN_WINDOW -> "Outside the check-in window"
        BleAccessError.NO_TERMINAL -> "No active terminal for this resource"
        BleAccessError.INVALID_TICKET_RESPONSE -> "Invalid check-in ticket response"
        BleAccessError.TICKET_EXPIRED -> "Check-in ticket has expired"
    }
)
