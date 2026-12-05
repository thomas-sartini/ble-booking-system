package ch.hslu.blebooking.mobile.api.main

import ch.hslu.blebooking.mobile.ble.Terminal
import ch.hslu.blebooking.mobile.model.BleAccessResult
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.model.UserProfile
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Public API exposed by the shared Mobile Core to native
 * Android and iOS applications.
 *
 * Provides authentication, booking, and resource-access
 * operations using platform-independent application models.
 *
 * Backend communication, session management, and token
 * handling are encapsulated within the Mobile Core.
 *
 * BLE protocol orchestration belongs to the core; native apps provide packet transport.
 *
 * Operations complete normally on success and throw
 * [MobileCoreException] on expected application or
 * communication failures.
 */
interface MobileCoreApi {

    /**
     * Restores a session and prepares its device identity when a provider is configured.
     * Temporary failures preserve tokens and return Failed, allowing restoration to be retried.
     */
    @Throws(CancellationException::class)
    suspend fun restoreSession(): SessionRestoreResult

    /**
     * Authenticates a user using the provided credentials.
     *
     * Authentication tokens are managed internally and
     * are not exposed to native applications.
     * When a device key provider is configured, the core also prepares the user's identity.
     * If identity preparation fails after authentication, restoreSession can retry it.
     *
     * @param identifier The user's authentication identifier.
     * @param password The user's password.
     * @throws MobileCoreException If authentication fails
     * or a communication error occurs.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun login(
        identifier: String,
        password: String
    )

    /**
     * Terminates the current authenticated session.
     *
     * Coordinates backend session termination and
     * local credential cleanup.
     *
     * @throws MobileCoreException If the operation fails.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun logout()

    /**
     * Retrieves the current user's upcoming and ongoing BOOKED or CHECKED_IN bookings.
     * The backend filters ownership and end time and orders results by start time.
     *
     * @return A list of active [Booking] objects,
     * or an empty list if no active bookings exist.
     * @throws MobileCoreException If the operation fails.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun getActiveBookings(): List<Booking>

    /**
     * Performs check-in for a booking at the selected scan candidate.
     * Ticket retrieval, terminal authentication and the encrypted protocol stay inside core.
     * Booking data and advertised names are not authorization evidence.
     *
     * Fetches fresh online credentials using the session's T-082 identity, validates them and
     * passes them to the internal protocol. Tickets are never persisted or exposed to the UI.
     * The secure protocol is still unimplemented: successful online preparation currently reports
     * BleAccessException(NOT_IMPLEMENTED), without opening BLE or reporting check-in success.
     * Missing transport reports NOT_CONFIGURED before any HTTP request.
     */
    @Throws(BleAccessException::class, MobileCoreException::class, CancellationException::class)
    suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult

    /**
     * Requests and validates a fresh online ticket, then discards it. No BLE connection, terminal
     * authentication or physical check-in is performed. No ticket is returned or cached.
     */
    @Throws(BleAccessException::class, MobileCoreException::class, CancellationException::class)
    suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal)

    /**
     * Performs check-out using the booking and selected terminal, without a check-in ticket.
     * The core authenticates the terminal, proves the device identity and verifies the receipt.
     * Scaffold: currently reports NOT_IMPLEMENTED or NOT_CONFIGURED, just like checkIn.
     */
    @Throws(BleAccessException::class, MobileCoreException::class, CancellationException::class)
    suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult

    /**
     * Retrieves the profile of the currently authenticated user.
     *
     * @return The [UserProfile] of the current user.
     * @throws MobileCoreException If the request fails or session is invalid.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun getUserProfile(): UserProfile
}
