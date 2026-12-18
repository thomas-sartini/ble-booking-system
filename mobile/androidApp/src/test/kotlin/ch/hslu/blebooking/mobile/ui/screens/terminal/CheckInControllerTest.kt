package ch.hslu.blebooking.mobile.ui.screens.terminal

import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.communication.ble.*
import ch.hslu.blebooking.mobile.communication.ble.model.*
import ch.hslu.blebooking.mobile.feature.booking.model.*
import ch.hslu.blebooking.mobile.feature.user.model.*
import ch.hslu.blebooking.mobile.feature.device.model.*
import ch.hslu.blebooking.mobile.feature.terminal.model.*
import ch.hslu.blebooking.mobile.feature.session.model.*
import ch.hslu.blebooking.mobile.api.storage.*
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CheckInControllerTest {
    private val booking = Booking("42", "3", Instant.parse("2026-12-05T10:00:00Z"),
        Instant.parse("2026-12-05T12:00:00Z"), BookingStatus.BOOKED)
    private val terminal = Terminal("AA:BB:CC:DD:EE:FF", "untrusted-advertisement")

    @Test
    fun openingScreenDoesNotRequestTicketAndConnectUsesSelectedBooking() = runTest {
        val core = FakeCore(listOf(booking))
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        assertEquals(0, core.checkInCalls)
        assertEquals(booking, controller.state.value.booking)
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(1, core.checkInCalls)
        assertEquals(booking, core.selectedBooking)
        assertEquals(terminal, core.selectedTerminal)
        assertEquals(CheckInMessage.COMPLETED, controller.state.value.message)
        assertEquals(BookingStatus.CHECKED_IN, controller.state.value.booking?.status)
        assertFalse(controller.state.value.finished)
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(1, core.checkOutCalls)
        assertEquals(BookingStatus.CHECKED_IN, core.selectedBooking?.status)
        assertTrue(controller.state.value.finished)
    }

    @Test
    fun doubleTapAndCompletedOperationCannotStartAnotherAttempt() = runTest {
        val response = CompletableDeferred<BleAccessResult>()
        val core = FakeCore(listOf(booking)).apply { result = { response.await() } }
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        controller.checkIn(terminal)
        runCurrent()
        assertTrue(controller.state.value.running)
        assertEquals(1, core.checkInCalls)
        response.complete(BleAccessResult("test-operation", BleAccessStatus.COMPLETED))
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(1, core.checkInCalls)
        assertFalse(controller.state.value.running)
    }

    @Test
    fun noBookingOrUnavailableBookingNeverInvokesCheckIn() = runTest {
        val core = FakeCore(listOf(booking.copy(status = BookingStatus.CANCELLED)))
        val controller = CheckInController(core, this)
        controller.loadBooking(null)
        controller.checkIn(terminal)
        assertEquals(CheckInMessage.CHOOSE_BOOKING, controller.state.value.message)
        assertEquals(0, core.bookingCalls)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(CheckInMessage.BOOKING_UNAVAILABLE, controller.state.value.message)
        assertEquals(0, core.checkInCalls)
    }

    @Test
    fun checkedInBookingUsesCheckOut() = runTest {
        val checkedIn = booking.copy(status = BookingStatus.CHECKED_IN)
        val core = FakeCore(listOf(checkedIn))
        val controller = CheckInController(core, this)
        controller.loadBooking(checkedIn.id)
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(0, core.checkInCalls)
        assertEquals(1, core.checkOutCalls)
        assertEquals(checkedIn, core.selectedBooking)
        assertEquals(CheckInMessage.COMPLETED, controller.state.value.message)
        assertTrue(controller.state.value.finished)
    }

    @Test
    fun mapsCoreFailuresAndRetriesOnlyOnAnotherTap() = runTest {
        val errors = listOf(
            BleAccessException(BleAccessError.DEVICE_REVOKED) to CheckInMessage.DEVICE,
            BleAccessException(BleAccessError.BOOKING_NOT_ACTIVE) to CheckInMessage.BOOKING_UNAVAILABLE,
            BleAccessException(BleAccessError.OUTSIDE_CHECKIN_WINDOW) to CheckInMessage.OUTSIDE_WINDOW,
            BleAccessException(BleAccessError.NO_TERMINAL) to CheckInMessage.NO_TERMINAL,
            BleAccessException(BleAccessError.TICKET_EXPIRED) to CheckInMessage.EXPIRED,
            BleAccessException(BleAccessError.INVALID_TICKET_RESPONSE) to CheckInMessage.INVALID_RESPONSE,
            BleAccessException(BleAccessError.NOT_IMPLEMENTED) to CheckInMessage.NOT_IMPLEMENTED,
            BleConnectionException(BleError.UNAVAILABLE, "adapter disabled") to CheckInMessage.BLUETOOTH_UNAVAILABLE,
            BleConnectionException(BleError.CHANNEL_OPEN_FAILED, "PSM 128") to CheckInMessage.TERMINAL_UNREACHABLE,
            BleConnectionException(BleError.HELLO_TIMEOUT) to CheckInMessage.CONNECTION_TIMED_OUT,
            BleConnectionException(BleError.TERMINAL_AUTHENTICATION_FAILED) to CheckInMessage.SECURITY_FAILED,
            BleConnectionException(BleError.TERMINAL_REJECTED_PROOF) to CheckInMessage.TERMINAL_REJECTED,
            MobileCoreException(MobileCoreErrorCode.NETWORK_ERROR) to CheckInMessage.NETWORK,
            MobileCoreException(MobileCoreErrorCode.UNAUTHORIZED) to CheckInMessage.SESSION_EXPIRED,
            MobileCoreException(MobileCoreErrorCode.FORBIDDEN) to CheckInMessage.FORBIDDEN
        )
        for ((error, expected) in errors) {
            val core = FakeCore(listOf(booking)).apply { result = { throw error } }
            val controller = CheckInController(core, this)
            controller.loadBooking("42")
            runCurrent()
            controller.checkIn(terminal)
            runCurrent()
            assertEquals(expected, controller.state.value.message)
            assertFalse(controller.state.value.running)
            assertFalse(controller.state.value.finished)
            assertEquals(1, core.checkInCalls)
            core.result = { BleAccessResult("retry", BleAccessStatus.COMPLETED) }
            controller.checkIn(terminal)
            runCurrent()
            assertEquals(2, core.checkInCalls)
        }
    }

    @Test
    fun uncertainResultCannotBeRetriedAsANewCheckIn() = runTest {
        val core = FakeCore(listOf(booking)).apply {
            result = { BleAccessResult("pending-operation", BleAccessStatus.OUTCOME_UNKNOWN) }
        }
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(CheckInMessage.UNKNOWN, controller.state.value.message)
        assertTrue(controller.state.value.pendingRecovery)
        assertFalse(controller.state.value.finished)
        core.recoverResult = { BleAccessResult("pending-operation", BleAccessStatus.COMPLETED) }
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(1, core.checkInCalls)
        assertEquals(1, core.recoverCalls)
        assertEquals(CheckInMessage.COMPLETED, controller.state.value.message)
    }

    @Test
    fun retryableResultSwitchesToRecovery() = runTest {
        val core = FakeCore(listOf(booking)).apply {
            result = { BleAccessResult("full", BleAccessStatus.RETRYABLE) }
            recoverResult = { BleAccessResult("full", BleAccessStatus.COMPLETED) }
        }
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(CheckInMessage.RETRYABLE, controller.state.value.message)
        assertTrue(controller.state.value.pendingRecovery)
        assertFalse(controller.state.value.finished)
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(1, core.recoverCalls)
        assertEquals(1, core.checkInCalls)
        assertTrue(controller.state.value.finished)
    }

    @Test
    fun doorOpenKeepsTheActionAvailableForRetry() = runTest {
        val core = FakeCore(listOf(booking)).apply {
            result = { throw BleConnectionException(BleError.DOOR_OPEN) }
        }
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(CheckInMessage.DOOR_OPEN, controller.state.value.message)
        assertFalse(controller.state.value.running)
        assertFalse(controller.state.value.finished)
        core.result = { BleAccessResult("retry", BleAccessStatus.COMPLETED) }
        controller.checkIn(terminal)
        runCurrent()
        assertEquals(2, core.checkInCalls)
        assertEquals(CheckInMessage.COMPLETED, controller.state.value.message)
    }

    @Test
    fun savedOperationOfThisBookingSwitchesToRecovery() = runTest {
        val core = FakeCore(listOf(booking)).apply {
            result = { throw BleAccessException(BleAccessError.PENDING_OPERATION) }
        }
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        controller.checkIn(terminal)
        runCurrent()
        assertFalse(controller.state.value.pendingRecovery)
        core.pendingInfo = PendingOperationInfo(42L, 3L, "CHECK_IN")
        controller.checkIn(terminal)
        runCurrent()
        assertTrue(controller.state.value.pendingRecovery)
        assertEquals(CheckInMessage.UNKNOWN, controller.state.value.message)
    }

    @Test
    fun previewUsesBackendPreparationOnlyAndAllowsFreshRetry() = runTest {
        val core = FakeCore(listOf(booking))
        val controller = CheckInController(core, this)
        controller.loadBooking("42")
        runCurrent()
        assertEquals(0, core.previewCalls)
        controller.previewTicket(terminal)
        runCurrent()
        assertEquals(CheckInMessage.TICKET_READY, controller.state.value.message)
        assertEquals(booking, core.selectedBooking)
        assertEquals(terminal, core.selectedTerminal)
        assertFalse(controller.state.value.finished)
        core.previewResult = { throw BleAccessException(BleAccessError.OUTSIDE_CHECKIN_WINDOW) }
        controller.previewTicket(terminal)
        runCurrent()
        assertEquals(CheckInMessage.OUTSIDE_WINDOW, controller.state.value.message)
        assertEquals(2, core.previewCalls)
        assertEquals(0, core.checkInCalls)
    }

    @Test
    fun previewBlocksDoubleTapAndMissingBooking() = runTest {
        val core = FakeCore(listOf(booking))
        val gate = CompletableDeferred<Unit>()
        core.previewResult = { gate.await() }
        val controller = CheckInController(core, this)
        controller.previewTicket(terminal)
        runCurrent()
        assertEquals(0, core.previewCalls)
        controller.loadBooking("42")
        runCurrent()
        controller.previewTicket(terminal)
        controller.previewTicket(terminal)
        runCurrent()
        assertTrue(controller.state.value.running)
        assertEquals(1, core.previewCalls)
        gate.complete(Unit)
        runCurrent()
        assertFalse(controller.state.value.running)
        assertEquals(0, core.checkInCalls)
    }

    private class FakeCore(private val bookings: List<Booking>) : MobileCoreApi {
        var previewCalls = 0
        var previewResult: suspend () -> Unit = {}
        override suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) {
            previewCalls++
            selectedBooking = booking
            selectedTerminal = terminal
            previewResult()
        }
        var checkInCalls = 0
        var checkOutCalls = 0
        var bookingCalls = 0
        var selectedBooking: Booking? = null
        var selectedTerminal: Terminal? = null
        var result: suspend () -> BleAccessResult = { BleAccessResult("test-operation", BleAccessStatus.COMPLETED) }
        override suspend fun getActiveBookings(): List<Booking> { bookingCalls++; return bookings }
        var pendingInfo: PendingOperationInfo? = null
        var recoverCalls = 0
        var recoverResult: suspend () -> BleAccessResult = { error("Not used") }
        override suspend fun getPendingOperationInfo(): PendingOperationInfo? = pendingInfo
        override suspend fun recoverPendingOperation(terminal: Terminal): BleAccessResult {
            recoverCalls++
            return recoverResult()
        }
        override suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult {
            checkInCalls++
            selectedBooking = booking
            selectedTerminal = terminal
            return result()
        }
        override suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult {
            checkOutCalls++
            selectedBooking = booking
            selectedTerminal = terminal
            return result()
        }
        override suspend fun restoreSession(): SessionRestoreResult = error("Not used")
        override suspend fun login(identifier: String, password: String) = error("Not used")
        override suspend fun requestPasswordReset(email: String) = error("Not used")
        override suspend fun logout() = error("Not used")
        override suspend fun getUserProfile(): UserProfile = error("Not used")
    }
}
