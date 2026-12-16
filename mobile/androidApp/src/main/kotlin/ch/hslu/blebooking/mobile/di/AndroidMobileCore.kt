package ch.hslu.blebooking.mobile.di

import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.feature.booking.model.Booking
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Runs synchronous storage and Keystore work away from the UI thread.
 * The native BLE adapter continues to dispatch its callbacks on the main thread.
 */
internal class AndroidMobileCore(
    private val delegate: MobileCoreApi,
    private val dispatcher: CoroutineDispatcher
) : MobileCoreApi {
    override suspend fun restoreSession() = withContext(dispatcher) { delegate.restoreSession() }
    override suspend fun login(identifier: String, password: String) =
        withContext(dispatcher) { delegate.login(identifier, password) }
    override suspend fun requestPasswordReset(email: String) =
        withContext(dispatcher) { delegate.requestPasswordReset(email) }
    override suspend fun logout() = withContext(dispatcher) { delegate.logout() }
    override suspend fun getActiveBookings() = withContext(dispatcher) { delegate.getActiveBookings() }
    override suspend fun getPendingOperationInfo() = withContext(dispatcher) { delegate.getPendingOperationInfo() }
    override suspend fun recoverPendingOperation(terminal: Terminal) =
        withContext(dispatcher) { delegate.recoverPendingOperation(terminal) }
    override suspend fun checkIn(booking: Booking, terminal: Terminal) =
        withContext(dispatcher) { delegate.checkIn(booking, terminal) }
    override suspend fun checkOut(booking: Booking, terminal: Terminal) =
        withContext(dispatcher) { delegate.checkOut(booking, terminal) }
    override suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) =
        withContext(dispatcher) { delegate.previewCheckInTicket(booking, terminal) }
    override suspend fun getUserProfile() = withContext(dispatcher) { delegate.getUserProfile() }
}
