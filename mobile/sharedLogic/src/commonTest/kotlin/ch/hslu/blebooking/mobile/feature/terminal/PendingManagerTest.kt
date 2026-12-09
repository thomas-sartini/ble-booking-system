package ch.hslu.blebooking.mobile.feature.terminal

import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingAction
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.pending.TerminalKeyStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PendingManagerTest {
    private val storage = MemorySecureStorage()
    private val store = PendingProofStore(storage)
    private val keys = TerminalKeyStore(storage)
    private val manager = PendingManager(store, keys)
    private val identity = DeviceIdentity(1, 12, "dkid", "alias")
    private val op = "9b1e6c2a-1234-4567-89ab-123456789abc"
    private fun operation(action: PendingAction = PendingAction.CHECK_IN) =
        PendingProofStore.Pending(op, 42, 7, 3, "key", "dkid", action = action)

    @Test
    fun markedOperationIsPendingUntilItsReceiptIsStored() {
        manager.mark(1, operation())
        assertEquals(operation(), manager.current(1))
        assertFailsWith<BleAccessException> { manager.requireNone(1) }
            .also { assertEquals(BleAccessError.PENDING_OPERATION, it.reason) }

        manager.complete(1, op, buildJsonObject { put("en", 1) })

        assertNull(manager.current(1))
        manager.requireNone(1)
        assertNotNull(store.readReceipt(1, op))
        assertEquals(listOf(op), store.ownOutbox(1))
    }

    @Test
    fun persistedFormatStaysReadableByEarlierBuilds() {
        manager.mark(1, operation())
        assertEquals("$op|42|7|3|key|dkid", storage.entries["ble_pending_checkin_1"])
        manager.mark(1, operation(PendingAction.CHECK_OUT))
        assertEquals("$op|42|7|3|key|dkid|N|O", storage.entries["ble_pending_checkin_1"])
        assertEquals(PendingAction.CHECK_OUT, manager.current(1)?.action)
    }

    @Test
    fun retryableMarkIsKeptAndRejectedOperationIsDropped() {
        manager.mark(1, operation())
        manager.markRetryable(1, op)
        assertTrue(manager.current(1)!!.retryable)

        manager.clearRejected(1, "other-operation")
        assertNotNull(manager.current(1))
        manager.clearRejected(1, op)
        assertNull(manager.current(1))
    }

    @Test
    fun markerWrittenByAnEarlierBuildIsReadWithoutTerminalKey() {
        storage.entries["ble_pending_checkin_1"] = "$op|42|7"
        val legacy = manager.current(1)!!
        assertEquals(42, legacy.bookingId)
        assertEquals("", legacy.terminalPublicKey)
    }

    @Test
    fun checkOutNeedsThePinnedTerminalOfTheBooking() {
        val missing = assertFailsWith<BleAccessException> { manager.checkOutTarget(identity, 42, 3) }
        assertEquals(BleAccessError.NOT_CONFIGURED, missing.reason)

        keys.savePin(1, 42, 7, 3, "key")
        val target = manager.checkOutTarget(identity, 42, 3)
        assertEquals("", target.op)
        assertEquals(PendingAction.CHECK_OUT, target.action)
        assertEquals(7, target.terminalId)

        val otherResource = assertFailsWith<BleAccessException> { manager.checkOutTarget(identity, 42, 4) }
        assertEquals(BleAccessError.NO_TERMINAL, otherResource.reason)
    }

    @Test
    fun checkOutDoesNotHideAnUnrelatedPendingOperation() {
        keys.savePin(1, 42, 7, 3, "key")
        manager.mark(1, operation(PendingAction.CHECK_IN))
        val error = assertFailsWith<BleAccessException> { manager.checkOutTarget(identity, 42, 3) }
        assertEquals(BleAccessError.PENDING_OPERATION, error.reason)
    }

    @Test
    fun unfinishedCheckOutIsContinuedNotRestarted() {
        keys.savePin(1, 42, 7, 3, "key")
        manager.mark(1, operation(PendingAction.CHECK_OUT))
        assertEquals(op, manager.checkOutTarget(identity, 42, 3).op)
    }

    @Test
    fun terminalKeyAndUpdateAreRememberedPerTerminal() {
        assertNull(manager.cachedUpdate(7))
        keys.saveUpdate(7, "update")
        assertEquals("update", manager.cachedUpdate(7))
        assertNull(manager.cachedUpdate(8))
        assertFalse(storage.entries.isEmpty())
    }
}
