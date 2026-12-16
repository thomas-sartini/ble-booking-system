package ch.hslu.blebooking.mobile.feature.terminal

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessStatus
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingAction
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.FakeTerminal.ProofReply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AccessManagerTest {
    private suspend fun fixture(onProof: (TerminalFixture) -> Unit = {}) =
        TerminalFixture(onProof).also { it.prepareDeviceKey() }

    @Test
    fun checkInRunsTheProtocolInOrderAndStoresTheReceipt() = runTest {
        val f = fixture()
        val result = f.access.checkIn(f.attempt())

        assertEquals(BleAccessStatus.COMPLETED, result.status)
        assertEquals(listOf("HELLO", "UPDATE", "AUTH_REQ", "PROOF", "SYNC"), f.terminal.types)
        assertNull(f.pending.current(1))
        assertNotNull(f.store.readReceipt(1, result.operationId))
    }

    @Test
    fun theMarkerIsWrittenBeforeTheProofIsSent() = runTest {
        var markerAtProof: PendingProofStore.Pending? = null
        val f = fixture { markerAtProof = it.store.pending(1) }
        f.access.checkIn(f.attempt())

        assertEquals(42, markerAtProof?.bookingId)
        assertEquals(PendingAction.CHECK_IN, markerAtProof?.action)
    }

    @Test
    fun anUnreadableAnswerLeavesTheOutcomeUnknownAndTheMarker() = runTest {
        val f = fixture()
        f.terminal.proofReply = ProofReply.SILENT
        val result = f.access.checkIn(f.attempt())

        assertEquals(BleAccessStatus.OUTCOME_UNKNOWN, result.status)
        assertEquals(result.operationId, f.pending.current(1)?.op)
        assertNull(f.store.readReceipt(1, result.operationId))
    }

    @Test
    fun aReceiptWithABadSignatureIsNotAccepted() = runTest {
        val f = fixture()
        f.terminal.proofReply = ProofReply.BAD_SIGNATURE
        val result = f.access.checkIn(f.attempt())

        assertEquals(BleAccessStatus.OUTCOME_UNKNOWN, result.status)
        assertNotNull(f.pending.current(1))
        assertNull(f.store.readReceipt(1, result.operationId))
    }

    @Test
    fun aFullTerminalMakesTheOperationRetryable() = runTest {
        val f = fixture()
        f.terminal.proofReply = ProofReply.STORAGE_FULL
        val result = f.access.checkIn(f.attempt())

        assertEquals(BleAccessStatus.RETRYABLE, result.status)
        assertTrue(f.pending.current(1)!!.retryable)
        assertEquals("SYNC", f.terminal.types.last())
    }

    @Test
    fun aRejectedProofFailsWithItsPhaseAndDropsTheMarker() = runTest {
        val f = fixture()
        f.terminal.proofReply = ProofReply.REJECT
        val error = assertFailsWith<BleConnectionException> { f.access.checkIn(f.attempt()) }

        assertEquals(BleError.TERMINAL_REJECTED_PROOF, error.reason)
        assertTrue(error.message!!.contains("PROOF"))
        assertNull(f.pending.current(1))
    }

    @Test
    fun anExpiredTicketIsStoppedBeforeAnyMessageIsSent() = runTest {
        val f = fixture()
        assertFailsWith<Exception> { f.access.checkIn(f.attempt(validForSeconds = -1)) }
        assertTrue(f.terminal.received.isEmpty())
        assertNull(f.pending.current(1))
    }

    @Test
    fun checkOutSendsNoUpdateWhenNoneIsCachedAndAuthenticatesWithTheBooking() = runTest {
        val f = fixture()
        f.terminal.dkid = f.identity.dkid
        val saved = PendingProofStore.Pending("", 42, f.terminal.terminalId, f.terminal.resourceId,
            f.terminal.publicKey, f.identity.dkid, action = PendingAction.CHECK_OUT)
        val result = f.access.checkOut(f.identity, f.target, saved, retry = false)

        assertEquals(BleAccessStatus.COMPLETED, result.status)
        assertEquals(listOf("HELLO", "AUTH_REQ", "PROOF", "SYNC"), f.terminal.types)
        val auth = f.terminal.received.first { it["t"].toString() == "\"AUTH_REQ\"" }
        assertEquals("\"CHECK_OUT\"", auth["act"].toString())
        assertEquals("42", auth["bid"].toString())
    }

    @Test
    fun checkOutCanRetryTheSameOperationAfterTheDoorIsClosed() = runTest {
        val f = fixture()
        f.terminal.dkid = f.identity.dkid
        f.terminal.proofReply = ProofReply.DOOR_OPEN
        val saved = PendingProofStore.Pending("", 42, f.terminal.terminalId, f.terminal.resourceId,
            f.terminal.publicKey, f.identity.dkid, action = PendingAction.CHECK_OUT)

        val error = assertFailsWith<BleConnectionException> {
            f.access.checkOut(f.identity, f.target, saved, retry = false)
        }

        assertEquals(BleError.DOOR_OPEN, error.reason)
        val pending = assertNotNull(f.pending.current(1))
        assertTrue(pending.retryable)
        assertNull(f.store.readReceipt(1, pending.op))

        f.terminal.proofReply = ProofReply.RECEIPT
        val result = f.access.checkOut(f.identity, f.target, pending, retry = true)

        assertEquals(BleAccessStatus.COMPLETED, result.status)
        assertEquals(pending.op, result.operationId)
        assertNull(f.pending.current(1))
        assertNotNull(f.store.readReceipt(1, result.operationId))
    }

    @Test
    fun checkOutSendsTheCachedUpdate() = runTest {
        val f = fixture()
        f.terminal.dkid = f.identity.dkid
        f.keys.saveUpdate(f.terminal.terminalId, "cached-update")
        val saved = PendingProofStore.Pending("", 42, f.terminal.terminalId, f.terminal.resourceId,
            f.terminal.publicKey, f.identity.dkid, action = PendingAction.CHECK_OUT)
        f.access.checkOut(f.identity, f.target, saved, retry = false)

        assertEquals(listOf("HELLO", "UPDATE", "AUTH_REQ", "PROOF", "SYNC"), f.terminal.types)
    }

    @Test
    fun recoveryAsksTheTerminalAndCompletesWithTheReceipt() = runTest {
        val f = fixture()
        f.terminal.dkid = f.identity.dkid
        f.access.checkIn(f.attempt().also { f.terminal.proofReply = ProofReply.SILENT })
        val unresolved = f.pending.current(1)!!
        f.terminal.received.clear()
        f.terminal.proofReply = ProofReply.RECEIPT

        val result = f.access.recover(f.identity, null, f.target, unresolved)

        assertEquals(BleAccessStatus.COMPLETED, result.status)
        assertEquals(unresolved.op, result.operationId)
        val auth = f.terminal.received.first { it["t"].toString() == "\"AUTH_REQ\"" }
        assertEquals("\"QUERY\"", auth["act"].toString())
        assertNull(f.pending.current(1))
    }
}
