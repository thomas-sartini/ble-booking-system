package ch.hslu.blebooking.mobile.feature.terminal.ticket

import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** Never carry raw response bodies/decoder causes (which may contain signed credentials) to UI. */
internal fun ApiResult.Error.toTicketException(): Exception {
    if (this is ApiResult.DecodingError) return BleAccessException(BleAccessError.INVALID_TICKET_RESPONSE)
    if (this is ApiResult.HttpError && status.value == 409) {
        val eligibility = when (errorCode) {
            "DEVICE_REVOKED" -> BleAccessError.DEVICE_REVOKED
            "BOOKING_NOT_ACTIVE" -> BleAccessError.BOOKING_NOT_ACTIVE
            "OUTSIDE_CHECKIN_WINDOW" -> BleAccessError.OUTSIDE_CHECKIN_WINDOW
            "NO_TERMINAL" -> BleAccessError.NO_TERMINAL
            else -> null
        }
        if (eligibility != null) return BleAccessException(eligibility)
    }
    val code = when (this) {
        is ApiResult.HttpError -> if (status.value in 500..599) MobileCoreErrorCode.SERVER_ERROR
            else MobileCoreErrorCode.fromHttpStatus(status.value)
        is ApiResult.NetworkError, is ApiResult.Timeout -> MobileCoreErrorCode.NETWORK_ERROR
        else -> MobileCoreErrorCode.UNKNOWN_ERROR
    }
    return MobileCoreException(code, code.message)
}
