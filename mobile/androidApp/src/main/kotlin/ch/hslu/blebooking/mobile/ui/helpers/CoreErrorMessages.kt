package ch.hslu.blebooking.mobile.ui.helpers

import androidx.annotation.StringRes
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** UI messages never expose backend or platform exception text. */
@StringRes
fun coreErrorMessage(error: Exception, @StringRes fallback: Int): Int =
    when ((error as? MobileCoreException)?.code) {
        MobileCoreErrorCode.NETWORK_ERROR -> R.string.ticket_network
        MobileCoreErrorCode.UNAUTHORIZED -> R.string.bookings_session_expired
        MobileCoreErrorCode.FORBIDDEN -> R.string.ticket_forbidden
        MobileCoreErrorCode.DEVICE_KEY_ERROR -> R.string.ticket_device
        else -> fallback
    }
