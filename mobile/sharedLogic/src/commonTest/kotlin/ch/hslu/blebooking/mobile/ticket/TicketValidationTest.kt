package ch.hslu.blebooking.mobile.ticket

import ch.hslu.blebooking.mobile.communication.dto.response.TicketResponse
import ch.hslu.blebooking.mobile.crypto.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.device.FakeKeyProvider
import ch.hslu.blebooking.mobile.model.error.BleAccessError
import ch.hslu.blebooking.mobile.model.error.BleAccessException
import ch.hslu.blebooking.mobile.ticket.TicketTestFixture.Companion.jws
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class TicketValidationTest {
    @Test
    fun rejectsWrongBookingResourceTerminalAndDeviceBeforeProtocol() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val otherKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(2))
            val invalid = listOf(
                f.response.copy(ticket = jws(f.claims(bookingId = 43))),
                f.response.copy(ticket = jws(f.claims(devicePublicKey = otherKey))),
                f.response.copy(terminal = f.response.terminal.copy(id = 0)),
                f.response.copy(terminal = f.response.terminal.copy(id = 8)),
                f.response.copy(terminal = f.response.terminal.copy(resourceId = 4)),
                f.response.copy(terminalUpdate = jws("""{"tid":8,"iat":1,"ack":0}""", "bk-update+jwt")),
                f.response.copy(terminalUpdate = jws("""{"tid":7,"iat":1,"ack":-1}""", "bk-update+jwt"))
            )
            for (response in invalid) assertRejected(f, response)
        } finally { f.close() }
    }

    @Test
    fun rejectsInvalidJwsTypesEncodingsAndRequiredClaimsBeforeProtocol() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val invalid = listOf(
                f.response.copy(ticket = ""),
                f.response.copy(ticket = "a".repeat(1025)),
                f.response.copy(ticket = "_w." + f.response.ticket.substringAfter('.')),
                f.response.copy(ticket = f.response.ticket + "="),
                f.response.copy(ticket = " " + f.response.ticket),
                f.response.copy(ticket = jws(f.claims(), algorithm = "none")),
                f.response.copy(ticket = jws(f.claims(), type = "bk-update+jwt")),
                f.response.copy(ticket = jws("{}")),
                f.response.copy(ticket = jws("[]")),
                f.response.copy(ticket = jws(f.claims().replace("\"bid\":42", "\"bid\":\"42\""))),
                f.response.copy(ticket = jws(f.claims().replace("CHECK_IN", "CHECK_OUT"))),
                f.response.copy(ticket = jws(f.claims().replace("9b1e6c2a-1234-4567-89ab-123456789abc", "bad-id"))),
                f.response.copy(terminalUpdate = "a".repeat(513)),
                f.response.copy(terminalUpdate = jws("{}", "bk-update+jwt")),
                f.response.copy(terminal = f.response.terminal.copy(publicKey = f.publicKey + "=")),
                f.response.copy(terminal = f.response.terminal.copy(publicKey = "A".repeat(87))),
                f.response.copy(terminal = f.response.terminal.copy(publicKey = f.publicKey.dropLast(1) + "B"))
            )
            for (response in invalid) assertRejected(f, response)
        } finally { f.close() }
    }

    @Test
    fun rejectsInvalidOrInconsistentLifetimeBeforeProtocol() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val issued = f.now.epochSeconds
            for (response in listOf(
                f.response.copy(expiresAt = "not-a-time"),
                f.response.copy(expiresAt = f.now.toString()),
                f.response.copy(ticket = jws(f.claims().replace("\"nbf\":$issued", "\"nbf\":${issued + 1}"))),
                f.response.copy(ticket = jws(f.claims().replace("\"exp\":${issued + 1800}", "\"exp\":${issued + 1801}")))
            )) assertRejected(f, response)
        } finally { f.close() }
    }

    @Test
    fun acceptsUnknownResponseAndPayloadFieldsWithoutRewritingSignedData() = runTest {
        val f = TicketTestFixture()
        try {
            f.prepareIdentity()
            val ticket = jws(f.claims().dropLast(1) + ",\"futureField\":true}")
            val response = f.response.copy(ticket = ticket)
            f.body = Json.encodeToString(response).dropLast(1) + ",\"futureField\":true}"
            f.service.checkIn(f.booking, f.target)
            assertEquals(ticket, f.attempts.single().ticket)
            assertEquals(response.terminalUpdate, f.attempts.single().terminalUpdate)
            assertFalse(response.toString().contains(ticket))
        } finally { f.close() }
    }

    private suspend fun assertRejected(f: TicketTestFixture, response: TicketResponse) {
        f.body = Json.encodeToString(response)
        val error = assertFailsWith<BleAccessException> { f.service.checkIn(f.booking, f.target) }
        assertEquals(BleAccessError.INVALID_TICKET_RESPONSE, error.reason)
        assertNull(error.cause)
        assertTrue(f.attempts.isEmpty())
        assertEquals(0, f.connections)
    }
}
