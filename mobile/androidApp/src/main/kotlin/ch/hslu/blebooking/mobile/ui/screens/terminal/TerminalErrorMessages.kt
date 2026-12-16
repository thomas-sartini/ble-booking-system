package ch.hslu.blebooking.mobile.ui.screens.terminal

import ch.hslu.blebooking.mobile.communication.ble.*
import ch.hslu.blebooking.mobile.communication.ble.model.*
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

internal fun messageFor(error: Exception): CheckInMessage = when (error) {
    is BleConnectionException -> when (error.reason) {
        BleError.UNAVAILABLE, BleError.PERMISSION_DENIED -> CheckInMessage.BLUETOOTH_UNAVAILABLE
        BleError.DEVICE_NOT_FOUND, BleError.CONNECTION_FAILED, BleError.GATT_DISCOVERY_FAILED,
        BleError.SERVICE_NOT_FOUND, BleError.PSM_DISCOVERY_FAILED, BleError.INVALID_PSM,
        BleError.CHANNEL_OPEN_FAILED, BleError.DISCONNECTED -> CheckInMessage.TERMINAL_UNREACHABLE
        BleError.PSM_DISCOVERY_TIMEOUT, BleError.L2CAP_CONNECT_TIMEOUT,
        BleError.TLS_HANDSHAKE_TIMEOUT, BleError.TIMEOUT, BleError.SESSION_SETUP_TIMEOUT,
        BleError.MESSAGE_READ_TIMEOUT, BleError.MESSAGE_WRITE_TIMEOUT, BleError.HELLO_TIMEOUT,
        BleError.UPDATE_TIMEOUT, BleError.AUTH_REQUEST_TIMEOUT -> CheckInMessage.CONNECTION_TIMED_OUT
        BleError.UNSUPPORTED_SECURITY_PROFILE, BleError.TLS_HANDSHAKE_FAILED,
        BleError.TERMINAL_AUTHENTICATION_FAILED ->
            CheckInMessage.SECURITY_FAILED
        BleError.TERMINAL_REJECTED_UPDATE, BleError.TERMINAL_REJECTED_AUTH_REQUEST,
        BleError.TERMINAL_REJECTED_PROOF -> CheckInMessage.TERMINAL_REJECTED
        BleError.DOOR_OPEN -> CheckInMessage.DOOR_OPEN
        else -> CheckInMessage.CONNECTION_FAILED
    }
    is BleAccessException -> when (error.reason) {
        BleAccessError.DEVICE_REVOKED -> CheckInMessage.DEVICE
        BleAccessError.BOOKING_NOT_ACTIVE -> CheckInMessage.BOOKING_UNAVAILABLE
        BleAccessError.OUTSIDE_CHECKIN_WINDOW -> CheckInMessage.OUTSIDE_WINDOW
        BleAccessError.NO_TERMINAL -> CheckInMessage.NO_TERMINAL
        BleAccessError.TICKET_EXPIRED -> CheckInMessage.EXPIRED
        BleAccessError.INVALID_TICKET_RESPONSE -> CheckInMessage.INVALID_RESPONSE
        BleAccessError.NOT_CONFIGURED -> CheckInMessage.UNAVAILABLE
        BleAccessError.NOT_IMPLEMENTED -> CheckInMessage.NOT_IMPLEMENTED
        BleAccessError.PENDING_OPERATION -> CheckInMessage.UNKNOWN
    }
    is MobileCoreException -> when (error.code) {
        MobileCoreErrorCode.NETWORK_ERROR -> CheckInMessage.NETWORK
        MobileCoreErrorCode.UNAUTHORIZED -> CheckInMessage.SESSION_EXPIRED
        MobileCoreErrorCode.FORBIDDEN -> CheckInMessage.FORBIDDEN
        MobileCoreErrorCode.NOT_FOUND -> CheckInMessage.BOOKING_UNAVAILABLE
        MobileCoreErrorCode.DEVICE_KEY_ERROR -> CheckInMessage.DEVICE
        else -> CheckInMessage.FAILED
    }
    else -> CheckInMessage.FAILED
}
