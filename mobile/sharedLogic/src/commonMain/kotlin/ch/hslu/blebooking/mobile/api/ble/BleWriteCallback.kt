package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.communication.ble.model.BleError

interface BleWriteCallback {
    /** null means the complete record was written through TLS, not terminal confirmation. */
    fun onComplete(error: BleError?)
}
