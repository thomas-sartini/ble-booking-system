package ch.hslu.blebooking.mobile.ticket

import ch.hslu.blebooking.mobile.access.CheckInProtocol
import ch.hslu.blebooking.mobile.api.ble.BleConnection
import ch.hslu.blebooking.mobile.api.ble.BleConnectionListener
import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.application.*
import ch.hslu.blebooking.mobile.ble.*
import ch.hslu.blebooking.mobile.communication.dto.model.TicketTerminal
import ch.hslu.blebooking.mobile.communication.dto.response.TicketResponse
import ch.hslu.blebooking.mobile.communication.networking.*
import ch.hslu.blebooking.mobile.crypto.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.device.*
import ch.hslu.blebooking.mobile.model.BleAccessResult
import ch.hslu.blebooking.mobile.model.BleAccessStatus
import ch.hslu.blebooking.mobile.model.Booking
import ch.hslu.blebooking.mobile.model.BookingStatus
import ch.hslu.blebooking.mobile.ticket.CheckInAttempt
import ch.hslu.blebooking.mobile.token.TokenManager
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.*
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*

/** Synthetic signatures exercise structure and transport, not cryptographic authenticity. */
internal class TicketTestFixture {
    val now = Instant.fromEpochSeconds(Clock.System.now().epochSeconds)
    var currentTime = now
    val booking = Booking("42", "3", now, Instant.fromEpochSeconds(now.epochSeconds + 3600), BookingStatus.BOOKED)
    val target = Terminal("native-reference", "untrusted-name")
    val storage = MemorySecureStorage()
    val tokens = TokenManager(storage).also { it.storeTokens("access", "refresh") }
    val provider = FakeKeyProvider()
    val manager = DeviceKeyManager(provider, DeviceIdentityStorage(storage))
    val publicKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(1))
    val response = TicketResponse(jws(claims()), Instant.fromEpochSeconds(now.epochSeconds + 1800).toString(),
        TicketTerminal(7, 3, publicKey), jws("""{"tid":7,"iat":${now.epochSeconds},"ack":0}""", "bk-update+jwt"))
    var body = Json.encodeToString(response)
    var status = HttpStatusCode.OK
    var userId = 1
    var ticketFailure: Exception? = null
    var entered: CompletableDeferred<Unit>? = null
    var release: CompletableDeferred<Unit>? = null
    var unauthorizedOnce = false
    var refreshed = false
    var connections = 0
    val paths = mutableListOf<String>()
    val attempts = mutableListOf<CheckInAttempt>()
    val transport = object : BleManager {
        override fun connect(terminal: Terminal, listener: BleConnectionListener): BleConnection {
            connections++
            error("Ticket retrieval must not open native BLE")
        }
    }
    val engine = MockEngine { request ->
        val path = request.url.encodedPath
        paths += path
        val headers = headersOf(HttpHeaders.ContentType, "application/json")
        when (path) {
            "/auth/login" -> respond("""{"accessToken":"access","refreshToken":"refresh"}""", HttpStatusCode.OK, headers)
            "/devices" -> {
                assertEquals(HttpMethod.Get, request.method)
                val keyId = DeviceKeyEncoding.computeDkid(FakeKeyProvider.publicKey(1))
                respond("""[{"id":12,"keyId":"$keyId","name":"Phone","createdAt":"2026-12-01T10:00:00Z","revokedAt":null}]""",
                    HttpStatusCode.OK, headers)
            }
            "/users/me" -> respond("""{"id":$userId,"email":"user@example.com","username":"user","firstName":"Test","lastName":"User","role":"STUDENT"}""", HttpStatusCode.OK, headers)
            "/bookings/42/tickets" -> {
                assertEquals(HttpMethod.Post, request.method)
                assertEquals(if (refreshed) "Bearer renewed" else "Bearer access", request.headers[HttpHeaders.Authorization])
                assertTrue(request.body.contentType?.match(ContentType.Application.Json) == true)
                val json = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                assertEquals(setOf("deviceId"), json.keys)
                assertFalse(json.getValue("deviceId").jsonPrimitive.isString)
                assertEquals(12L, json.getValue("deviceId").jsonPrimitive.long)
                entered?.complete(Unit)
                release?.await()
                ticketFailure?.let { throw it }
                if (unauthorizedOnce) {
                    unauthorizedOnce = false
                    respond("{}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
                } else respond(body, status, headers)
            }
            "/auth/refresh" -> {
                refreshed = true
                respond("""{"accessToken":"renewed","refreshToken":"renewed-refresh"}""", HttpStatusCode.OK, headers)
            }
            "/auth/logout" -> respond("", HttpStatusCode.NoContent)
            else -> error("Unexpected endpoint: $path")
        }
    }
    val client = HttpClientFactory.create(engine, "https://mock.test/", tokens)
    val api = BackendApiClient(client)
    val devices = DeviceService(api, manager, "Phone")
    val session = SessionService(tokens, AuthService(tokens, api), UserService(api), devices)
    val service = AccessService(api, session, transport, CheckInProtocol { passedTransport, attempt ->
        assertTrue(passedTransport === transport)
        attempts += attempt
        BleAccessResult("test-operation", BleAccessStatus.COMPLETED)
    }, object : Clock { override fun now() = currentTime })

    suspend fun prepareIdentity() {
        val key = manager.generateKeyPair(1)
        manager.saveIdentity(1, 12, key.dkid)
    }

    fun claims(bookingId: Long = 42, devicePublicKey: String = publicKey): String {
        val iat = now.epochSeconds
        return """{"jti":"9b1e6c2a-1234-4567-89ab-123456789abc","bid":$bookingId,"tid":7,"rid":3,"act":"CHECK_IN","dpk":"$devicePublicKey","iat":$iat,"nbf":$iat,"exp":${iat + 1800},"bend":${iat + 3600}}"""
    }

    fun close() = client.close()

    companion object {
        fun jws(payload: String, type: String = "bk-ticket+jwt", algorithm: String = "ES256"): String {
            val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            val header = """{"alg":"$algorithm","kid":"test-key","typ":"$type"}"""
            val signature = ByteArray(64).apply { this[31] = 1; this[63] = 1 }
            return listOf(header.encodeToByteArray(), payload.encodeToByteArray(), signature).joinToString(".") { base64.encode(it) }
        }
    }
}
