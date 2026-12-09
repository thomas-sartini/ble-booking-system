package ch.hslu.blebooking.mobile.communication.ble.model

/** Discovery only; application records use L2CAP CoC + TLS (Contract v4, section 7). */
object TerminalBleProfile {
    const val SERVICE_UUID = "fd698d10-c5c7-429b-9fb3-18a41dd73998"
    /** Read two unsigned little-endian bytes; valid dynamic PSM range is 0x0080..0x00ff. */
    const val PSM_CHARACTERISTIC_UUID = "3f596a06-9996-4c2c-86a0-2ab2dcf73531"
    const val MAX_MESSAGE_BYTES = 2048
}
