package ch.hslu.blebooking.mobile.ui.screens.bookings

import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.booking.model.BookingStatus
import ch.hslu.blebooking.mobile.feature.session.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.terminal.model.PendingOperationInfo
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookingsViewModelTest {
    private val booking = Booking("1", "3", Instant.parse("2026-12-05T10:00:00Z"),
        Instant.parse("2026-12-05T12:00:00Z"), BookingStatus.BOOKED)
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun pullToRefreshKeepsTheListVisibleWhileLoading() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = FakeApi { gate.await(); listOf(booking) }
        gate.complete(Unit)
        val viewModel = BookingsViewModel(api)
        runCurrent()
        assertEquals(BookingsState.Ready(listOf(booking)), viewModel.state.value)

        val second = CompletableDeferred<Unit>()
        api.load = { second.await(); listOf(booking) }
        viewModel.refresh()
        runCurrent()
        assertTrue(viewModel.refreshing.value)
        assertEquals(BookingsState.Ready(listOf(booking)), viewModel.state.value)
        second.complete(Unit)
        runCurrent()
        assertFalse(viewModel.refreshing.value)
    }

    @Test
    fun failedRefreshStopsTheIndicator() = runTest(dispatcher) {
        val api = FakeApi { listOf(booking) }
        val viewModel = BookingsViewModel(api)
        runCurrent()
        api.load = { throw IllegalStateException("offline") }
        viewModel.refresh()
        runCurrent()
        assertFalse(viewModel.refreshing.value)
        assertEquals(BookingsState.Failed(), viewModel.state.value)
    }

    @Test
    fun explicitLoadShowsLoadingNotTheRefreshIndicator() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = FakeApi { listOf(booking) }
        val viewModel = BookingsViewModel(api)
        runCurrent()
        api.load = { gate.await(); listOf(booking) }
        viewModel.loadBookings()
        assertEquals(BookingsState.Loading, viewModel.state.value)
        assertFalse(viewModel.refreshing.value)
        gate.complete(Unit)
        runCurrent()
    }

    private class FakeApi(var load: suspend () -> List<Booking>) : MobileCoreApi {
        override suspend fun getActiveBookings(): List<Booking> = load()
        override suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) = error("Not used")
        override suspend fun getPendingOperationInfo(): PendingOperationInfo? = null
        override suspend fun recoverPendingOperation(terminal: Terminal): BleAccessResult = error("Not used")
        override suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult = error("Not used")
        override suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult = error("Not used")
        override suspend fun restoreSession(): SessionRestoreResult = error("Not used")
        override suspend fun login(identifier: String, password: String) = error("Not used")
        override suspend fun requestPasswordReset(email: String) = error("Not used")
        override suspend fun logout() = error("Not used")
        override suspend fun getUserProfile(): UserProfile = error("Not used")
    }
}
