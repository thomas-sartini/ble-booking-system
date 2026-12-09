package ch.hslu.blebooking.mobile.feature.terminal

import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.communication.networking.BackendApiClient
import ch.hslu.blebooking.mobile.communication.networking.HttpClientFactory
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.TicketTerminal
import ch.hslu.blebooking.mobile.communication.networking.dto.response.TicketResponse
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.terminal.pending.TerminalKeyStore
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketManager
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class TicketManagerTest {
    private val now = Instant.fromEpochSeconds(Clock.System.now().epochSeconds)
    private val clock = object : Clock { override fun now() = now }
    private val storage = MemorySecureStorage()
    private val keys = TerminalKeyStore(storage)
    private val devicePublicKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(1))
    private val identity = DeviceIdentity(1, 12, DeviceKeyEncoding.computeDkid(FakeKeyProvider.publicKey(1)), "alias")
    private val terminalKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(2))

    private fun jws(payload: String, type: String): String {
        val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val header = """{"alg":"ES256","kid":"k","typ":"$type"}"""
        val signature = ByteArray(64).apply { this[31] = 1; this[63] = 1 }
        return listOf(header.encodeToByteArray(), payload.encodeToByteArray(), signature)
            .joinToString(".") { base64.encode(it) }
    }

    private fun update(terminalId: Long, issuedAt: Long, ack: Long) =
        jws("""{"tid":$terminalId,"iat":$issuedAt,"ack":$ack}""", "bk-update+jwt")

    private fun ticketResponse(update: String): String {
        val iat = now.epochSeconds
        val claims = """{"jti":"9b1e6c2a-1234-4567-89ab-123456789abc","bid":42,"tid":7,"rid":3,"act":"CHECK_IN",""" +
            """"dpk":"$devicePublicKey","iat":$iat,"nbf":$iat,"exp":${iat + 1800},"bend":${iat + 3600}}"""
        return Json.encodeToString(TicketResponse(jws(claims, "bk-ticket+jwt"),
            Instant.fromEpochSeconds(iat + 1800).toString(), TicketTerminal(7, 3, terminalKey), update))
    }

    private fun manager(body: String, status: HttpStatusCode = HttpStatusCode.OK): TicketManager {
        val engine = MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }
        return TicketManager(BackendApiClient(HttpClientFactory.create(engine, "https://mock.test/")), clock, keys)
    }

    @Test
    fun issuedTicketIsValidatedAndTheTerminalIsRememberedForCheckOut() = runTest {
        val ticketUpdate = update(7, now.epochSeconds, 0)
        val attempt = manager(ticketResponse(ticketUpdate)).issueAndPin(identity, 42, 3, Terminal("ref"))

        assertEquals(7, attempt.terminalId)
        assertEquals(42, attempt.bookingId)
        assertEquals(7, keys.pin(1, 42)?.terminalId)
        assertEquals(terminalKey, keys.pin(1, 42)?.publicKey)
        assertEquals(ticketUpdate, keys.update(7))
    }

    @Test
    fun aTicketForAnotherResourceIsRejected() = runTest {
        val tickets = manager(ticketResponse(update(7, now.epochSeconds, 0)))
        assertFailsWith<Exception> { tickets.issue(identity, 42, Terminal("ref"), resourceId = 99) }
    }

    @Test
    fun aBackendErrorFailsWithoutRememberingAnything() = runTest {
        val tickets = manager("{}", HttpStatusCode.InternalServerError)
        assertFailsWith<Exception> { tickets.issueAndPin(identity, 42, 3, Terminal("ref")) }
        assertEquals(null, keys.pin(1, 42))
    }

    @Test
    fun theNewestUpdateWins() {
        val tickets = manager("{}")
        val older = update(7, 100, 5)
        val newer = update(7, 200, 1)
        val sameTimeHigherAck = update(7, 100, 9)

        keys.saveUpdate(7, newer)
        assertEquals(newer, tickets.latestUpdate(7, older))
        keys.saveUpdate(7, older)
        assertEquals(newer, tickets.latestUpdate(7, newer))
        keys.saveUpdate(7, sameTimeHigherAck)
        assertEquals(sameTimeHigherAck, tickets.latestUpdate(7, older))
    }

    @Test
    fun anUnusableCachedUpdateFallsBackToTheTicketsOne() {
        val tickets = manager("{}")
        val fromTicket = update(7, 100, 5)

        assertEquals(fromTicket, tickets.latestUpdate(7, fromTicket))
        keys.saveUpdate(7, "garbage")
        assertEquals(fromTicket, tickets.latestUpdate(7, fromTicket))
        keys.saveUpdate(7, update(8, 999, 999))
        assertEquals(fromTicket, tickets.latestUpdate(7, fromTicket))
        assertNotNull(keys.update(7))
    }
}
