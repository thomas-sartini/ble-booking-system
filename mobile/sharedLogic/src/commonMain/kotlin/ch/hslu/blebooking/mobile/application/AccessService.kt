package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.access.CheckInProtocol
import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.ble.Terminal
import ch.hslu.blebooking.mobile.communication.dto.request.IssueTicketRequest
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.model.BleAccessResult
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.error.BleAccessError
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.ticket.CheckInAttempt
import ch.hslu.blebooking.mobile.ticket.TicketValidator
import ch.hslu.blebooking.mobile.ticket.toTicketException
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Orchestrates access operations; ticket validation and secure protocol stay in dedicated packages. */
internal class AccessService(
    private val apiClient: ApiClient,
    private val sessionService: SessionService,
    private val bleManager: BleManager? = null,
    private val checkInProtocol: CheckInProtocol = CheckInProtocol.Unimplemented,
    private val clock: Clock = Clock.System
) {
    /** Attempt-local preparation; no cache/persistence/prefetch. Only the HTTP client's auth refresh may retry. */
    suspend fun checkIn(booking: Booking, terminal: Terminal): BleAccessResult {
        currentCoroutineContext().ensureActive() // Ensure coroutine is active
        val bleManager = requireBleManager()
        return withTicket(booking, terminal) { attempt -> checkInProtocol.authorize(bleManager, attempt) }
    }

    /** Online ticket inspection only. Discards credentials and never invokes the BLE protocol. */
    suspend fun previewCheckInTicket(booking: Booking, terminal: Terminal) {
        withTicket(booking, terminal) { Unit }
    }

    private suspend fun <T> withTicket(
        booking: Booking,
        terminal: Terminal,
        consume: suspend (CheckInAttempt) -> T
    ): T {
        currentCoroutineContext().ensureActive()
        val bookingId = validateId(booking.id) ?: invalidInput()
        val resourceId = validateId(booking.resourceId) ?: invalidInput()
        if (terminal.deviceRef.isBlank()) invalidInput()

        return sessionService.withRegisteredDevice { identity ->
            val response = when (val result = apiClient.issueCheckInTicket(bookingId, IssueTicketRequest(identity.deviceId))) {
                is ApiResult.Success -> result.data
                is ApiResult.Error -> throw result.toTicketException()
            }
            val attempt = TicketValidator.prepare(response, bookingId, resourceId, identity, terminal, clock.now())
            currentCoroutineContext().ensureActive()
            TicketValidator.requireFresh(attempt, clock.now())
            consume(attempt)
        }
    }

    /** Check-out has no ticket; its secure protocol is a separate task. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun checkOut(booking: Booking, terminal: Terminal): BleAccessResult {
        currentCoroutineContext().ensureActive()
        requireBleManager()
        throw BleAccessException(BleAccessError.NOT_IMPLEMENTED)
    }

    private fun validateId(id: String): Long? = id.toLongOrNull()?.takeIf { it > 0 }

    private fun requireBleManager(): BleManager = bleManager  ?: throw BleAccessException(BleAccessError.NOT_CONFIGURED)

    private fun invalidInput(): Nothing = throw MobileCoreException(
        MobileCoreErrorCode.VALIDATION_ERROR, "A valid booking, resource and native terminal reference are required"
    )
}
