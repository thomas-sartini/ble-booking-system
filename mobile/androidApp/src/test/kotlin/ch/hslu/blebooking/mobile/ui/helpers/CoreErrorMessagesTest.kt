package ch.hslu.blebooking.mobile.ui.helpers

import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import org.junit.Test
import org.junit.Assert.assertEquals

class CoreErrorMessagesTest {
    private val fallback = R.string.ticket_expired

    private fun message(code: MobileCoreErrorCode) =
        coreErrorMessage(MobileCoreException(code, "backend detail"), fallback)

    @Test
    fun mapsKnownCodesToDedicatedMessages() {
        assertEquals(R.string.ticket_network, message(MobileCoreErrorCode.NETWORK_ERROR))
        assertEquals(R.string.bookings_session_expired, message(MobileCoreErrorCode.UNAUTHORIZED))
        assertEquals(R.string.ticket_forbidden, message(MobileCoreErrorCode.FORBIDDEN))
        assertEquals(R.string.ticket_device, message(MobileCoreErrorCode.DEVICE_KEY_ERROR))
    }

    @Test
    fun usesFallbackForOtherCodes() {
        assertEquals(fallback, message(MobileCoreErrorCode.SERVER_ERROR))
    }

    @Test
    fun usesFallbackForNonCoreExceptions() {
        assertEquals(fallback, coreErrorMessage(IllegalStateException("boom"), fallback))
    }
}
