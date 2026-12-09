package ch.hslu.blebooking.mobile.feature.terminal.ticket

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.communication.networking.dto.request.IssueTicketRequest
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.terminal.crypto.SignedPayloadDecoder
import ch.hslu.blebooking.mobile.feature.terminal.pending.TerminalKeyStore
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Entry point of the ticket feature: requests the online check-in ticket, validates it, and keeps
 * the terminal key and signed update that go with it. Tickets are never persisted or exposed.
 */
internal class TicketManager(
    private val apiClient: ApiClient,
    private val clock: Clock,
    private val keys: TerminalKeyStore
) {
    /**
     * Requests and validates a ticket. [resourceId] is null only when upgrading a legacy pending
     * marker, which did not record the resource: the ticket's own resource is used then.
     */
    suspend fun issue(identity: DeviceIdentity, bookingId: Long, terminal: Terminal,
                      resourceId: Long? = null): CheckInAttempt {
        val response = when (val result = apiClient.issueCheckInTicket(bookingId,
            IssueTicketRequest(identity.deviceId))) {
            is ApiResult.Success -> result.data
            is ApiResult.Error -> throw result.toTicketException()
        }
        return TicketValidator.prepare(response, bookingId, resourceId ?: response.terminal.resourceId,
            identity, terminal, clock.now())
    }

    /** Like [issue], then remembers the terminal key and latest update and checks freshness. */
    suspend fun issueAndPin(identity: DeviceIdentity, bookingId: Long, resourceId: Long,
                            terminal: Terminal): CheckInAttempt {
        val attempt = issue(identity, bookingId, terminal, resourceId)
        keys.savePin(identity.userId, bookingId, attempt.terminalId,
            attempt.resourceId, attempt.terminalPublicKey)
        keys.saveUpdate(attempt.terminalId, latestUpdate(attempt.terminalId, attempt.terminalUpdate))
        currentCoroutineContext().ensureActive()
        TicketValidator.requireFresh(attempt, clock.now())
        return attempt
    }

    /** The newer of the ticket's update and the one already cached for the terminal. */
    fun latestUpdate(terminalId: Long, ticketUpdate: String): String {
        val cached = keys.update(terminalId) ?: return ticketUpdate
        fun values(token: String): Pair<Long, Long>? = runCatching {
            val claims = SignedPayloadDecoder.claims(token, "bk-update+jwt", 512)
            if ((claims["tid"] as? JsonPrimitive)?.longOrNull != terminalId) return@runCatching null
            val iat = (claims["iat"] as? JsonPrimitive)?.longOrNull ?: return@runCatching null
            val ack = (claims["ack"] as? JsonPrimitive)?.longOrNull ?: return@runCatching null
            iat to ack
        }.getOrNull()
        val cachedValues = values(cached) ?: return ticketUpdate
        val ticketValues = values(ticketUpdate) ?: return ticketUpdate
        return if (cachedValues.first > ticketValues.first ||
            (cachedValues.first == ticketValues.first && cachedValues.second > ticketValues.second))
            cached else ticketUpdate
    }
}
