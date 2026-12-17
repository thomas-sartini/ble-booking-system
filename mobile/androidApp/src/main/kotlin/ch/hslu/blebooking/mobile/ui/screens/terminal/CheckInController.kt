package ch.hslu.blebooking.mobile.ui.screens.terminal

import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessStatus
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.booking.model.BookingStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class CheckInMessage {
    TICKET_READY, CHOOSE_BOOKING, BOOKING_UNAVAILABLE, NETWORK, SESSION_EXPIRED, FORBIDDEN, DEVICE,
    OUTSIDE_WINDOW, NO_TERMINAL, EXPIRED, INVALID_RESPONSE, CONNECTION_FAILED, UNAVAILABLE,
    BLUETOOTH_UNAVAILABLE, TERMINAL_UNREACHABLE, CONNECTION_TIMED_OUT, SECURITY_FAILED,
    TERMINAL_REJECTED, DOOR_OPEN, NOT_IMPLEMENTED, FAILED, COMPLETED, UNKNOWN, RETRYABLE
}

enum class TerminalUiPhase { IDLE, LOADING, READY, RUNNING, FINISHED }
enum class TerminalUiOperation { CHECK_IN, CHECK_OUT, RECOVERY }

data class CheckInUiState(
    val booking: Booking? = null,
    val phase: TerminalUiPhase = TerminalUiPhase.IDLE,
    val message: CheckInMessage? = null,
    val pendingRecovery: Boolean = false
) {
    val loading: Boolean get() = phase == TerminalUiPhase.LOADING
    val running: Boolean get() = phase == TerminalUiPhase.RUNNING
    val finished: Boolean get() = phase == TerminalUiPhase.FINISHED
    val operation: TerminalUiOperation? get() = when {
        pendingRecovery -> TerminalUiOperation.RECOVERY
        booking?.status == BookingStatus.CHECKED_IN -> TerminalUiOperation.CHECK_OUT
        booking != null -> TerminalUiOperation.CHECK_IN
        else -> null
    }
}

/** Presents check-in, check-out and recovery. The core owns every protocol decision. */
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
        mutableState.value = CheckInUiState(phase = TerminalUiPhase.LOADING)
        job = scope.launch {
            try {
                val pending = core.getPendingOperationInfo()
                val recovery = pending?.bookingId?.toString() == id
                // Recovery uses the saved operation, even if the backend has already moved
                // the booking out of the active list after the terminal opened the door.
                val booking = if (recovery) null else core.getActiveBookings()
                    .firstOrNull { it.id == id && it.status in setOf(BookingStatus.BOOKED, BookingStatus.CHECKED_IN) }
                mutableState.value = CheckInUiState(booking = booking, phase = TerminalUiPhase.READY,
                    pendingRecovery = recovery,
                    message = if (booking == null && !recovery) CheckInMessage.BOOKING_UNAVAILABLE else null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { mutableState.value = CheckInUiState(message = messageFor(e)) }
        }
    }

    fun checkIn(target: Terminal) {
        val current = state.value
        val booking = current.booking
        if (booking == null && !current.pendingRecovery) return
        if (current.loading || current.running || current.finished) return
        mutableState.value = current.copy(phase = TerminalUiPhase.RUNNING, message = null)
        job = scope.launch {
            try {
                val result = when (current.operation) {
                    TerminalUiOperation.RECOVERY -> core.recoverPendingOperation(target)
                    TerminalUiOperation.CHECK_OUT -> core.checkOut(requireNotNull(booking), target)
                    TerminalUiOperation.CHECK_IN -> core.checkIn(requireNotNull(booking), target)
                    null -> return@launch
                }
                val completed = result.status == BleAccessStatus.COMPLETED
                val checkedIn = completed && !current.pendingRecovery && booking?.status == BookingStatus.BOOKED
                mutableState.value = current.copy(
                    booking = if (checkedIn) booking.copy(status = BookingStatus.CHECKED_IN) else booking,
                    // An unconfirmed or retryable result stays pending: the next action asks the
                    // terminal how it ended instead of ending the screen.
                    pendingRecovery = result.status != BleAccessStatus.COMPLETED && current.operation != null,
                    phase = if (completed && !checkedIn) TerminalUiPhase.FINISHED else TerminalUiPhase.READY,
                    message = when (result.status) {
                        BleAccessStatus.COMPLETED -> CheckInMessage.COMPLETED
                        BleAccessStatus.OUTCOME_UNKNOWN -> CheckInMessage.UNKNOWN
                        BleAccessStatus.RETRYABLE -> CheckInMessage.RETRYABLE
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val pendingElsewhere = e is BleAccessException && e.reason == BleAccessError.PENDING_OPERATION
                mutableState.value = current.copy(
                    message = messageFor(e),
                    // A saved operation for this booking must be recovered, not started again.
                    pendingRecovery = current.pendingRecovery ||
                        (pendingElsewhere && pendingBelongsTo(booking))
                )
            } finally {
                if (state.value.running) {
                    mutableState.value = state.value.copy(phase = TerminalUiPhase.READY)
                }
            }
        }
    }

    private suspend fun pendingBelongsTo(booking: Booking?): Boolean = try {
        booking != null && core.getPendingOperationInfo()?.bookingId?.toString() == booking.id
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Diagnostic path: backend request and validation only, never the check-in protocol. */
    fun previewTicket(target: Terminal) {
        val current = state.value
        val booking = current.booking ?: return
        if (current.loading || current.running || current.finished) return
        mutableState.value = current.copy(phase = TerminalUiPhase.RUNNING, message = null)
        job = scope.launch {
            try {
                core.previewCheckInTicket(booking, target)

                mutableState.value = current.copy(
                    message = CheckInMessage.TICKET_READY
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.value = current.copy(
                    message = messageFor(e)
                )
            } finally {
                if (state.value.running) {
                    mutableState.value = state.value.copy(phase = TerminalUiPhase.READY)
                }
            }
        }
    }

}
