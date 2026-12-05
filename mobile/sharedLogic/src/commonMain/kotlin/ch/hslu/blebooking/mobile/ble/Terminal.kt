package ch.hslu.blebooking.mobile.ble

import ch.hslu.blebooking.mobile.api.ble.BleManager

/**
 * A native scan candidate. [deviceRef] is an opaque handle understood by the injected
 * [BleManager] (e.g. an Android device address or an iOS peripheral identifier).
 * It is neither the backend terminal ID nor proof of identity. [name] is untrusted display data.
 * The core authenticates the terminal against backend-provided identity during the handshake.
 */
data class Terminal(val deviceRef: String, val name: String? = null)
