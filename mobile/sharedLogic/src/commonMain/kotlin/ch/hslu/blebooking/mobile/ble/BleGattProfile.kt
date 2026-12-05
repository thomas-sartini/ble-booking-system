package ch.hslu.blebooking.mobile.ble

/** Shared native-transport configuration from BLE Access Protocol v1, section 7. */
object BleGattProfile {
    const val SERVICE_UUID = "9c537b4d-1395-4a13-854f-6d7b421731db"
    const val RX_CHARACTERISTIC_UUID = "8b0ed43e-09c3-46a3-8bb1-9ffd97e2eab8"
    const val TX_CHARACTERISTIC_UUID = "d576b251-4d71-41a3-8270-a62cd9d79769"
    // A request, not a guarantee: always report the actual negotiated write capacity.
    const val ANDROID_REQUESTED_MTU = 247
}
