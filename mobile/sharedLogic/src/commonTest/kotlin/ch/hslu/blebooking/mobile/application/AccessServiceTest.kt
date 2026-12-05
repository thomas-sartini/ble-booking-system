package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.api.main.MobileCoreFactory
import ch.hslu.blebooking.mobile.ble.*
import ch.hslu.blebooking.mobile.model.BleAccessStatus
import ch.hslu.blebooking.mobile.model.error.BleAccessError
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.ticket.TicketTestFixture
import ch.hslu.blebooking.mobile.ticket.TicketTestFixture.Companion.jws
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.http.HttpStatusCode
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.*
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json

class AccessServiceTest {
    @Test
    fun previewFetchesFreshTicketsWithoutProtocolBleOrStorage() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val stored = f.storage.entries.toMap()
            repeat(2) { f.service.previewCheckInTicket(f.booking, f.target) }
            assertEquals(2, f.paths.count { it.endsWith("/tickets") })
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
            assertEquals(stored, f.storage.entries)
        } finally { f.close() }
    }

    @Test
    fun previewRejectsBackendDenialMalformedAndExpiredTicketsWithoutBle() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            f.status = HttpStatusCode.Conflict
            f.body = """{"code":"OUTSIDE_CHECKIN_WINDOW"}"""
            assertEquals(BleAccessError.OUTSIDE_CHECKIN_WINDOW, assertFailsWith<BleAccessException> {
                f.service.previewCheckInTicket(f.booking, f.target)
            }.reason)
            f.status = HttpStatusCode.OK
            f.body = "{}"
            assertEquals(BleAccessError.INVALID_TICKET_RESPONSE, assertFailsWith<BleAccessException> {
                f.service.previewCheckInTicket(f.booking, f.target)
            }.reason)
            f.body = Json.encodeToString(f.response)
            f.currentTime = Instant.parse(f.response.expiresAt)
            assertEquals(BleAccessError.TICKET_EXPIRED, assertFailsWith<BleAccessException> {
                f.service.previewCheckInTicket(f.booking, f.target)
            }.reason)
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
        } finally { f.close() }
    }

    @Test
    fun handsCompleteUnchangedCredentialsToProtocolWithoutPersistingOrCaching() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val stored = f.storage.entries.toMap()
            assertEquals(BleAccessStatus.COMPLETED, f.service.checkIn(f.booking, f.target).status)
            val first = f.attempts.single()
            assertEquals(f.response.ticket, first.ticket)
            assertEquals(f.response.terminalUpdate, first.terminalUpdate)
            assertEquals(Instant.parse(f.response.expiresAt), first.expiresAt)
            assertEquals(42L, first.bookingId)
            assertEquals(12L, first.identity.deviceId)
            assertEquals(7L, first.terminalId)
            assertEquals(3L, first.resourceId)
            assertEquals(f.publicKey, first.terminalPublicKey)
            assertEquals(f.target, first.target)
            assertFalse(first.toString().contains(first.ticket))
            val fresh = f.response.copy(ticket = jws(f.claims().replace("123456789abc", "123456789abd")))
            f.body = Json.encodeToString(fresh)
            f.service.checkIn(f.booking, f.target)
            assertEquals(fresh.ticket, f.attempts.last().ticket)
            assertEquals(2, f.paths.count { it.endsWith("/tickets") })
            assertEquals(stored, f.storage.entries)
            assertEquals(0, f.connections)
        } finally { f.close() }
    }

    @Test
    fun rejectsInvalidInputBeforeHttp() = runTest {
        val f = TicketTestFixture()
        try {
            for (booking in listOf(f.booking.copy(id = "0"), f.booking.copy(id = "abc"), f.booking.copy(resourceId = "-1"))) {
                assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, assertFailsWith<MobileCoreException> {
                    f.service.checkIn(booking, f.target)
                }.code)
            }
            assertFailsWith<MobileCoreException> { f.service.checkIn(f.booking, f.target.copy(deviceRef = "")) }
            assertTrue(f.paths.isEmpty())
        } finally { f.close() }
    }

    @Test
    fun requiresCurrentUsersRegisteredIdentityWithoutRegisteringOrRotatingKeys() = runTest {
        val f = TicketTestFixture()
        try {
            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
                f.service.checkIn(f.booking, f.target)
            }.code)
            f.prepareIdentity()
            f.userId = 2
            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
                f.service.checkIn(f.booking, f.target)
            }.code)
            f.tokens.clearTokens()
            assertEquals(MobileCoreErrorCode.UNAUTHORIZED, assertFailsWith<MobileCoreException> {
                f.service.checkIn(f.booking, f.target)
            }.code)
            assertTrue(f.paths.all { it == "/users/me" })
            assertEquals(1, f.provider.generated)
            assertTrue(f.attempts.isEmpty())
        } finally { f.close() }
    }

    @Test
    fun eligibilityFailuresNeverReachProtocolOrNativeBle() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            f.status = HttpStatusCode.Conflict
            for (reason in listOf(BleAccessError.DEVICE_REVOKED, BleAccessError.BOOKING_NOT_ACTIVE,
                BleAccessError.OUTSIDE_CHECKIN_WINDOW, BleAccessError.NO_TERMINAL)) {
                f.body = """{"code":"${reason.name}","detail":"secret-payload"}"""
                val error = assertFailsWith<BleAccessException> { f.service.checkIn(f.booking, f.target) }
                assertEquals(reason, error.reason)
                assertFalse(error.toString().contains("secret-payload"))
            }
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
            assertEquals(1, f.provider.generated)
            assertTrue(f.provider.deleted.isEmpty())
        } finally { f.close() }
    }

    @Test
    fun httpAndNetworkFailuresNeverReachProtocol() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            for ((status, code) in listOf(HttpStatusCode.Unauthorized to MobileCoreErrorCode.UNAUTHORIZED,
                HttpStatusCode.Forbidden to MobileCoreErrorCode.FORBIDDEN,
                HttpStatusCode.NotFound to MobileCoreErrorCode.NOT_FOUND,
                HttpStatusCode.Conflict to MobileCoreErrorCode.CONFLICT,
                HttpStatusCode.TooManyRequests to MobileCoreErrorCode.TOO_MANY_REQUESTS,
                HttpStatusCode.ServiceUnavailable to MobileCoreErrorCode.SERVER_ERROR)) {
                f.status = status
                f.body = "{}"
                assertEquals(code, assertFailsWith<MobileCoreException> { f.service.checkIn(f.booking, f.target) }.code)
            }
            for (failure in listOf(SocketTimeoutException("timeout"), IOException("Connection reset"))) {
                f.ticketFailure = failure
                assertEquals(MobileCoreErrorCode.NETWORK_ERROR, assertFailsWith<MobileCoreException> {
                    f.service.checkIn(f.booking, f.target)
                }.code)
            }
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
        } finally { f.close() }
    }

    @Test
    fun rejectsMalformedResponseAndExpiryIncludingTimeSpentWaitingForHttp() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            for (body in listOf("{}", "not-json", Json.encodeToString(f.response).replace("\"id\":7", "\"id\":\"oops\""))) {
                f.body = body
                assertEquals(BleAccessError.INVALID_TICKET_RESPONSE, assertFailsWith<BleAccessException> {
                    f.service.checkIn(f.booking, f.target)
                }.reason)
            }
            f.body = Json.encodeToString(f.response)
            f.entered = CompletableDeferred()
            f.release = CompletableDeferred()
            val request = async { runCatching { f.service.checkIn(f.booking, f.target) } }
            f.entered!!.await()
            f.currentTime = Instant.parse(f.response.expiresAt)
            f.release!!.complete(Unit)
            assertEquals(BleAccessError.TICKET_EXPIRED, (request.await().exceptionOrNull() as BleAccessException).reason)
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
        } finally { f.close() }
    }

    @Test
    fun authenticatedTicketRequestUsesExistingRefreshMechanism() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            f.unauthorizedOnce = true
            f.service.checkIn(f.booking, f.target)
            assertTrue(f.refreshed)
            assertEquals(2, f.paths.count { it.endsWith("/tickets") })
            assertEquals(1, f.attempts.size)
        } finally { f.close() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun logoutWaitsForTicketAttemptAndCancellationReleasesSession() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            f.entered = CompletableDeferred()
            f.release = CompletableDeferred()
            val request = async { f.service.checkIn(f.booking, f.target) }
            f.entered!!.await()
            val logout = async { f.session.logout() }
            runCurrent()
            assertFalse(logout.isCompleted)
            request.cancel()
            assertFailsWith<CancellationException> { request.await() }
            logout.await()
            assertTrue(f.attempts.isEmpty())
            assertEquals(0, f.connections)
            assertNull(f.tokens.getAccessToken())
        } finally { f.close() }
    }

    @Test
    fun productionFactoryPreparesTicketButCannotReportSuccessWithoutSecureProtocol() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val core = MobileCoreFactory.create(f.storage, f.provider, "Phone", f.transport, f.engine)
            core.login("user@example.com", "password")
            f.paths.clear()
            assertEquals(BleAccessError.NOT_IMPLEMENTED, assertFailsWith<BleAccessException> {
                core.checkIn(f.booking, f.target)
            }.reason)
            assertEquals(listOf("/users/me", "/bookings/42/tickets"), f.paths)
            assertEquals(0, f.connections)
            val requests = f.paths.size
            assertEquals(BleAccessError.NOT_IMPLEMENTED, assertFailsWith<BleAccessException> {
                core.checkOut(f.booking, f.target)
            }.reason)
            assertEquals(requests, f.paths.size)
        } finally { f.close() }
    }

    @Test
    fun missingNativeTransportFailsBeforeAnyHttp() = runTest {
        val f = TicketTestFixture()
        try {
            val core = MobileCoreFactory.create(f.storage, f.provider, "Phone", f.engine)
            assertEquals(BleAccessError.NOT_CONFIGURED, assertFailsWith<BleAccessException> {
                core.checkIn(f.booking, f.target)
            }.reason)
            assertEquals(BleAccessError.NOT_CONFIGURED, assertFailsWith<BleAccessException> {
                core.checkOut(f.booking, f.target)
            }.reason)
            assertTrue(f.paths.isEmpty())
        } finally { f.close() }
    }
}
