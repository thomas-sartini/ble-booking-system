
package ch.hslu.blebooking.mobile.api

import ch.hslu.blebooking.mobile.model.AccessConfirmation
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.ResourceAccessRequest
import ch.hslu.blebooking.mobile.model.ResourceAccessResponse
import ch.hslu.blebooking.mobile.model.UserProfile
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.model.SessionRestoreResult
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
 * BLE communication is managed by the native applications.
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
     * Requests authorization to access a resource.
     *
     * @param request The resource-access request.
     * @return The resource-access response.
     * @throws MobileCoreException If the request is
     * rejected or a communication error occurs.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun requestAccess(
        request: ResourceAccessRequest
    ): ResourceAccessResponse

    /**
     * Confirms the outcome of a resource-access operation.
     *
     * @param confirmation The access confirmation data.
     * @throws MobileCoreException If the confirmation
     * is rejected or cannot be completed.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun confirmAccess(
        confirmation: AccessConfirmation
    )

    /**
     * Performs check-out for the specified resource.
     *
     * @param resourceId The identifier of the resource.
     * @throws MobileCoreException If check-out is
     * rejected or cannot be completed.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun checkOut(
        resourceId: String
    )

    /**
     * Retrieves the profile of the currently authenticated user.
     *
     * @return The [UserProfile] of the current user.
     * @throws MobileCoreException If the request fails or session is invalid.
     */
    @Throws(MobileCoreException::class, CancellationException::class)
    suspend fun getUserProfile(): UserProfile
}
