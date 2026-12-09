package ch.hslu.blebooking.mobile.feature.terminal.ticket

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.communication.networking.dto.response.TicketResponse
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.feature.terminal.crypto.SignedPayloadDecoder.claims
import ch.hslu.blebooking.mobile.feature.terminal.crypto.SignedPayloadDecoder.publicKey
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import kotlin.time.Instant
import kotlinx.serialization.json.*

/**
 * Checks the HTTPS response's structure, lifetime and bindings before protocol handoff.
 * Does not claim to verify backend signatures: the terminal does that. The secure handshake
 * must validate the terminal key as a P-256 point and authenticate the peer before AUTH_REQ.
 * Preserves both JWS strings verbatim; never reconstructs signed data.
 */
internal object TicketValidator {
    private val uuidPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

    fun prepare(
        response: TicketResponse,
        bookingId: Long,
        resourceId: Long,
        identity: DeviceIdentity,
        target: Terminal,
        now: Instant
    ): CheckInAttempt {
        val attempt = try {
            val expiresAt = Instant.parse(response.expiresAt)
            val terminal = response.terminal
            require(terminal.id > 0 && terminal.resourceId == resourceId)
            publicKey(terminal.publicKey)
            val ticket = claims(response.ticket, "bk-ticket+jwt", 1024)
            val update = claims(response.terminalUpdate, "bk-update+jwt", 512)
            require(ticket.number("bid") == bookingId)
            require(ticket.number("tid") == terminal.id && ticket.number("rid") == resourceId)
            require(ticket.string("act") == "CHECK_IN")
            require(uuidPattern.matches(ticket.string("jti")))
            require(DeviceKeyEncoding.computeDkid(publicKey(ticket.string("dpk"))) == identity.dkid)
            val issuedAt = ticket.number("iat")
            val expiry = ticket.number("exp")
            val bookingEnd = ticket.number("bend")
            require(issuedAt >= 0 && issuedAt <= Long.MAX_VALUE - 1800 && bookingEnd >= 600)
            require(ticket.number("nbf") == issuedAt)
            require(expiry >= issuedAt && expiry == minOf(issuedAt + 1800, bookingEnd - 600))
            require(expiresAt == Instant.fromEpochSeconds(expiry))
            require(update.number("tid") == terminal.id)
            require(update.number("iat") >= 0 && update.number("ack") >= 0)
            CheckInAttempt(bookingId, identity, target, response.ticket, ticket.string("jti"), expiresAt, terminal.id,
                resourceId, terminal.publicKey, response.terminalUpdate)
        } catch (_: IllegalArgumentException) {
            invalid()
        } catch (_: CharacterCodingException) {
            invalid()
        }
        requireFresh(attempt, now)
        return attempt
    }

    fun requireFresh(attempt: CheckInAttempt, now: Instant) {
        if (attempt.expiresAt <= now) throw BleAccessException(BleAccessError.TICKET_EXPIRED)
    }

    private fun JsonObject.string(name: String): String = requireNotNull(this[name]).jsonPrimitive.let {
        require(it.isString)
        it.content
    }

    private fun JsonObject.number(name: String): Long = requireNotNull(this[name]).jsonPrimitive.let {
        require(!it.isString)
        requireNotNull(it.longOrNull)
    }

    private fun invalid(): Nothing = throw BleAccessException(BleAccessError.INVALID_TICKET_RESPONSE)
}
