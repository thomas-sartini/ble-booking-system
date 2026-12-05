package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.ble.BleError

interface BleWriteCallback {
    /** null means successful GATT write; failures contain only transport-level information. */
    fun onComplete(error: BleError?)
}
