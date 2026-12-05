package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.ble.Terminal
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.model.BleAccessResult
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.UserProfile
import ch.hslu.blebooking.mobile.token.TokenStorage

/**
 * Internal implementation of [MobileCoreApi].
 *
 * Creates the application services internally and delegates
 * operations to them.
 *
 * Hides internal service orchestration from native
 * Android and iOS applications.
 *
 * Application and communication errors are propagated
 * to the caller through the public MobileCore API.
 */
internal class ServiceFacade(
    tokenStorage: TokenStorage,
    apiClient: ApiClient,
    deviceService: DeviceService? = null,
    bleManager: BleManager? = null
) : MobileCoreApi {
    private val authService = AuthService(tokenStorage, apiClient)
    private val bookingService = BookingService(apiClient)
    private val userService = UserService(apiClient)
    private val sessionService = SessionService(tokenStorage, authService, userService, deviceService)
    private val accessService = AccessService(apiClient, sessionService, bleManager)

    override suspend fun restoreSession() = sessionService.restoreSession()

    override suspend fun login(
        identifier: String,
        password: String
    ) {
        sessionService.login(identifier, password)
    }

    override suspend fun logout() {
        sessionService.logout()
    }

    override suspend fun getActiveBookings(): List<Booking> =
        bookingService.getActiveBookings()

    override suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult =
        accessService.checkIn(booking, terminal)

    override suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) =
        accessService.previewCheckInTicket(booking, terminal)

    override suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult =
        accessService.checkOut(booking, terminal)

    override suspend fun getUserProfile(): UserProfile =
        userService.getUserProfile()
}
