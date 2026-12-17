package ch.hslu.blebooking.mobile.api.main

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.booking.BookingService
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.session.SessionService
import ch.hslu.blebooking.mobile.feature.terminal.TerminalService
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.user.UserService
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile

/** Native API boundary. Component construction belongs to MobileCoreFactory. */
internal class ServiceFacade(
    private val sessionService: SessionService,
    private val bookingService: BookingService,
    private val userService: UserService,
    private val terminalService: TerminalService
) : MobileCoreApi {
    override suspend fun restoreSession() = sessionService.restoreSession()

    override suspend fun getPendingOperationInfo() = terminalService.getPendingOperationInfo()

    override suspend fun recoverPendingOperation(terminal: Terminal) =
        terminalService.recoverPendingOperation(terminal)

    override suspend fun login(
        identifier: String,
        password: String
    ) {
        sessionService.login(identifier, password)
    }

    override suspend fun requestPasswordReset(email: String) =
        sessionService.requestPasswordReset(email)

    override suspend fun logout() {
        sessionService.logout()
    }

    override suspend fun getActiveBookings(): List<Booking> =
        bookingService.getActiveBookings()

    override suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult =
        terminalService.checkIn(booking, terminal)

    override suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) =
        terminalService.previewCheckInTicket(booking, terminal)

    override suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult =
        terminalService.checkOut(booking, terminal)

    override suspend fun getUserProfile(): UserProfile =
        userService.getUserProfile()
}
