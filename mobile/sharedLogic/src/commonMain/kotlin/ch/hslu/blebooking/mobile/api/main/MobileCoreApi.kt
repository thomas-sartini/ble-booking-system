package ch.hslu.blebooking.mobile.api.main

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessResult
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import ch.hslu.blebooking.mobile.feature.terminal.model.PendingOperationInfo
import ch.hslu.blebooking.mobile.feature.session.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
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
 * BLE protocol orchestration belongs to core; native apps provide secure message transport.
 *
 * Operations complete normally on success and throw [MobileCoreException],
 * [BleAccessException] or [BleConnectionException] for expected failures.
 */
interface MobileCoreApi {


    /**
     * Restores stored credentials and prepares the current user's device identity.
     * Temporary failures preserve tokens and return Failed so restoration can be retried.
     *
     * @return Authenticated, Unauthenticated or Failed with an application error.
     */
    @Throws(CancellationException::class)
    suspend fun restoreSession(): SessionRestoreResult

    /**
     * Authenticates a user using the provided credentials.
     *
     * Authentication tokens are managed internally and
     * are not exposed to native applications.
     * The core also prepares the user's device identity. If that step fails after
     * authentication, [restoreSession] can retry it.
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
     * Requests a password reset email. On success, prompt the user to check their inbox
     * without confirming whether an account exists.
     * @throws MobileCoreException For invalid input, connectivity failures or API errors.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun requestPasswordReset(email: String)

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
     * Returns routing information for the signed-in user's unresolved check-in or check-out.
     * Credentials and terminal keys remain inside the core; returns null if none is pending.
     */
    @Throws(BleAccessException::class, MobileCoreException::class, CancellationException::class)
    suspend fun getPendingOperationInfo(): PendingOperationInfo?

    /**
     * Reconnects to [terminal] to recover the saved operation using its original ID.
     * A confirmed receipt completes it; an uncertain result stays pending. A retryable
     * storage-full operation may be repeated with the same ID after synchronization.
     *
     * @return The recovered operation's status and ID.
     * @throws BleAccessException If there is no pending operation to recover.
     */
    @Throws(BleAccessException::class, BleConnectionException::class, MobileCoreException::class, CancellationException::class)
    suspend fun recoverPendingOperation(terminal: Terminal): BleAccessResult

    /**
     * Performs check-in for a booking at the selected scan candidate.
     * Ticket retrieval, terminal authentication and the encrypted protocol stay inside core.
     * Booking data and advertised names are not authorization evidence.
     *
     * Fetches fresh online credentials using the session's T-082 identity, validates them and
     * passes them to the internal protocol. Tickets are never persisted or exposed to the UI.
     * Opens a secure BLE session only after ticket validation. It persists the operation ID,
     * signs and sends PROOF, then verifies and stores the signed terminal receipt before
     * reporting success. An uncertain result keeps the operation ID for authenticated QUERY;
     * STORAGE_FULL can be retried with that same ID after synchronization.
     * Connection/identification failures are exposed
     * as BleConnectionException; cancellation closes the native connection.
     * The result reports COMPLETED, OUTCOME_UNKNOWN or RETRYABLE.
     *
     * @param booking Booking to check in; its identity is verified against a fresh ticket.
     * @param terminal Selected scan candidate; its advertised name is not trusted.
     * @return The access outcome and operation ID.
     */
    @Throws(BleAccessException::class, BleConnectionException::class, MobileCoreException::class, CancellationException::class)
    suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult

    /**
     * Requests and validates a fresh online ticket, then discards it. No BLE connection, terminal
     * authentication or physical check-in is performed. No ticket is returned or cached.
     *
     * @param booking Booking for which to request a diagnostic ticket preview.
     * @param terminal Selected scan candidate used to validate the backend response.
     */
    @Throws(BleAccessException::class, MobileCoreException::class, CancellationException::class)
    suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal)

    /**
     * Performs check-out using the booking and selected terminal, without a check-in ticket.
     * The core authenticates the terminal, proves the device identity and verifies the receipt.
     * A retained terminal key from check-in is required to authenticate the same box.
     *
     * @param booking Checked-in booking to close.
     * @param terminal Selected terminal to contact.
     * @return The access outcome and operation ID.
     */
    @Throws(BleAccessException::class, BleConnectionException::class, MobileCoreException::class, CancellationException::class)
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
