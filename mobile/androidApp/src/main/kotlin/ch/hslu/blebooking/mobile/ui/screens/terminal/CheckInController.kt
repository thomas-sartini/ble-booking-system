package ch.hslu.blebooking.mobile.ui.screens.terminal

import android.util.Log
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.ble.*
import ch.hslu.blebooking.mobile.model.BleAccessStatus
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.BookingStatus
import ch.hslu.blebooking.mobile.model.error.BleAccessError
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class CheckInMessage {
    TICKET_READY, CHOOSE_BOOKING, BOOKING_UNAVAILABLE, NETWORK, SESSION_EXPIRED, FORBIDDEN, DEVICE,
    OUTSIDE_WINDOW, NO_TERMINAL, EXPIRED, INVALID_RESPONSE, UNAVAILABLE, FAILED, COMPLETED, UNKNOWN
}

data class CheckInUiState(
    val booking: Booking? = null,
    val loading: Boolean = false,
    val running: Boolean = false,
    val message: CheckInMessage? = null,
    val finished: Boolean = false
)

/** UI orchestration only: never receives, saves or interprets tickets or signed BLE data. */
class CheckInController(private val core: MobileCoreApi, private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(CheckInUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun loadBooking(id: String?) {
        if (job?.isActive == true) return
        if (id.isNullOrBlank()) {
            mutableState.value = CheckInUiState(message = CheckInMessage.CHOOSE_BOOKING)
            return
        }
        mutableState.value = CheckInUiState(loading = true)
        job = scope.launch {
            try {
                val booking = core.getActiveBookings().firstOrNull { it.id == id && it.status == BookingStatus.BOOKED }
                mutableState.value = CheckInUiState(booking = booking,
                    message = if (booking == null) CheckInMessage.BOOKING_UNAVAILABLE else null)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutableState.value = CheckInUiState(message = messageFor(e)) }
        }
    }

    fun checkIn(target: Terminal) {
        val current = state.value
        val booking = current.booking ?: return
        if (current.loading || current.running || current.finished) return
        mutableState.value = current.copy(running = true, message = null)
        job = scope.launch {
            try {
                val result = core.checkIn(booking, target)
                mutableState.value = current.copy(finished = true, message = when (result.status) {
                    BleAccessStatus.COMPLETED -> CheckInMessage.COMPLETED
                    BleAccessStatus.OUTCOME_UNKNOWN -> CheckInMessage.UNKNOWN
                })
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                mutableState.value = current.copy(message = messageFor(e))
            } finally {
                mutableState.value = state.value.copy(running = false)
            }
        }
    }

    /** Diagnostic path: backend request and validation only, never the check-in protocol. */
    fun previewTicket(target: Terminal) {
        val current = state.value
        val booking = current.booking ?: return
        if (current.loading || current.running || current.finished) return
        mutableState.value = current.copy(running = true, message = null)
        job = scope.launch {
            try {
                val response = core.previewCheckInTicket(booking, target)

                Log.d("CheckIn", "Core response: $response")

                mutableState.value = current.copy(
                    message = CheckInMessage.TICKET_READY
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CheckIn", "Core error: ${e.message}", e)

                mutableState.value = current.copy(
                    message = messageFor(e)
                )
            } finally {
                mutableState.value = state.value.copy(running = false)
            }
        }
    }

    private fun messageFor(error: Exception): CheckInMessage = when (error) {
        is BleAccessException -> when (error.reason) {
            BleAccessError.DEVICE_REVOKED -> CheckInMessage.DEVICE
            BleAccessError.BOOKING_NOT_ACTIVE -> CheckInMessage.BOOKING_UNAVAILABLE
            BleAccessError.OUTSIDE_CHECKIN_WINDOW -> CheckInMessage.OUTSIDE_WINDOW
            BleAccessError.NO_TERMINAL -> CheckInMessage.NO_TERMINAL
            BleAccessError.TICKET_EXPIRED -> CheckInMessage.EXPIRED
            BleAccessError.INVALID_TICKET_RESPONSE -> CheckInMessage.INVALID_RESPONSE
            BleAccessError.NOT_CONFIGURED, BleAccessError.NOT_IMPLEMENTED -> CheckInMessage.UNAVAILABLE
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
}
