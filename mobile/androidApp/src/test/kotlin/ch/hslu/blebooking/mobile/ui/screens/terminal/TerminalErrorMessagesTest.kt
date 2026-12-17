package ch.hslu.blebooking.mobile.ui.screens.terminal

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessError
import ch.hslu.blebooking.mobile.feature.terminal.model.BleAccessException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TerminalErrorMessagesTest {
    private fun ble(reason: BleError) = messageFor(BleConnectionException(reason))

    @Test
    fun doorOpenHasItsOwnMessage() {
        assertEquals(CheckInMessage.DOOR_OPEN, ble(BleError.DOOR_OPEN))
    }

    @Test
    fun bluetoothProblemsAskToTurnBluetoothOn() {
        assertEquals(CheckInMessage.BLUETOOTH_UNAVAILABLE, ble(BleError.UNAVAILABLE))
        assertEquals(CheckInMessage.BLUETOOTH_UNAVAILABLE, ble(BleError.PERMISSION_DENIED))
    }

    @Test
    fun unreachableTerminalErrorsShareOneMessage() {
        listOf(
            BleError.DEVICE_NOT_FOUND, BleError.CONNECTION_FAILED, BleError.GATT_DISCOVERY_FAILED,
            BleError.SERVICE_NOT_FOUND, BleError.PSM_DISCOVERY_FAILED, BleError.INVALID_PSM,
            BleError.CHANNEL_OPEN_FAILED, BleError.DISCONNECTED
        ).forEach { assertEquals(it.name, CheckInMessage.TERMINAL_UNREACHABLE, ble(it)) }
    }

    @Test
    fun everyTimeoutIsReportedAsTimedOut() {
        listOf(
            BleError.PSM_DISCOVERY_TIMEOUT, BleError.L2CAP_CONNECT_TIMEOUT, BleError.TLS_HANDSHAKE_TIMEOUT,
            BleError.TIMEOUT, BleError.SESSION_SETUP_TIMEOUT, BleError.MESSAGE_READ_TIMEOUT,
            BleError.MESSAGE_WRITE_TIMEOUT, BleError.HELLO_TIMEOUT, BleError.UPDATE_TIMEOUT,
            BleError.AUTH_REQUEST_TIMEOUT
        ).forEach { assertEquals(it.name, CheckInMessage.CONNECTION_TIMED_OUT, ble(it)) }
    }

    @Test
    fun securityAndRejectionErrorsAreSeparated() {
        listOf(BleError.UNSUPPORTED_SECURITY_PROFILE, BleError.TLS_HANDSHAKE_FAILED,
            BleError.TERMINAL_AUTHENTICATION_FAILED)
            .forEach { assertEquals(it.name, CheckInMessage.SECURITY_FAILED, ble(it)) }
        listOf(BleError.TERMINAL_REJECTED_UPDATE, BleError.TERMINAL_REJECTED_AUTH_REQUEST,
            BleError.TERMINAL_REJECTED_PROOF)
            .forEach { assertEquals(it.name, CheckInMessage.TERMINAL_REJECTED, ble(it)) }
    }

    @Test
    fun remainingTransportErrorsFallBackToConnectionFailed() {
        listOf(BleError.INVALID_MESSAGE, BleError.INVALID_STATE, BleError.READ_FAILED, BleError.WRITE_FAILED)
            .forEach { assertEquals(it.name, CheckInMessage.CONNECTION_FAILED, ble(it)) }
    }

    @Test
    fun everyBleErrorProducesAMessage() {
        BleError.entries.forEach { assertNotNull(it.name, ble(it)) }
    }

    @Test
    fun pendingOperationIsReportedAsUnknownOutcome() {
        assertEquals(CheckInMessage.UNKNOWN,
            messageFor(BleAccessException(BleAccessError.PENDING_OPERATION)))
        assertEquals(CheckInMessage.UNAVAILABLE,
            messageFor(BleAccessException(BleAccessError.NOT_CONFIGURED)))
    }

    @Test
    fun coreErrorsAndUnknownExceptionsAreMapped() {
        assertEquals(CheckInMessage.BOOKING_UNAVAILABLE,
            messageFor(MobileCoreException(MobileCoreErrorCode.NOT_FOUND)))
        assertEquals(CheckInMessage.DEVICE,
            messageFor(MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR)))
        assertEquals(CheckInMessage.FAILED, messageFor(IllegalStateException("boom")))
    }
}
