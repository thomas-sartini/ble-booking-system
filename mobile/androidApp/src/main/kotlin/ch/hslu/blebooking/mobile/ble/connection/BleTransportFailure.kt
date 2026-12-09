package ch.hslu.blebooking.mobile.ble.connection

import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import java.io.IOException

/** Diagnostics deliberately exclude peer data, certificates, tickets and keys. */
internal class BleTransportFailure(val error: BleError) : IOException(error.name)

internal fun Throwable.transportError(fallback: BleError): BleError =
    generateSequence(this) { it.cause }.filterIsInstance<BleTransportFailure>().firstOrNull()?.error
        ?: if (this is SecurityException) BleError.PERMISSION_DENIED else fallback
