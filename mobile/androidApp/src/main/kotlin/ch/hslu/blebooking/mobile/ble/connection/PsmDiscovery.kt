package ch.hslu.blebooking.mobile.ble.connection

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.util.Log
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.communication.ble.model.TerminalBleProfile
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.data.Data
import java.util.UUID

/** Nordic owns GATT discovery, request sequencing and characteristic decoding. No RX/TX. */
internal class PsmDiscovery(
    context: Context,
    private val found: (Int) -> Unit,
    private val failed: (BleError) -> Unit
) : BleManager(context) {
    private var characteristic: BluetoothGattCharacteristic? = null

    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        val service = gatt.getService(UUID.fromString(TerminalBleProfile.SERVICE_UUID))
        if (service == null) {
            Log.e(TAG, "GATT discovery: required service missing")
            failed(BleError.SERVICE_NOT_FOUND)
            return false
        }
        characteristic = service.getCharacteristic(UUID.fromString(TerminalBleProfile.PSM_CHARACTERISTIC_UUID))
        val properties = characteristic?.properties ?: 0
        val readable = (properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0
        Log.d(TAG, "GATT discovery: service found; PSM characteristic found=${characteristic != null}, properties=0x${properties.toString(16)}")
        if (characteristic == null || !readable) {
            Log.e(TAG, "GATT discovery: PSM characteristic is absent or not readable")
            failed(BleError.PSM_DISCOVERY_FAILED)
            return false
        }
        return true
    }

    override fun initialize() {
        Log.d(TAG, "GATT PSM characteristic read started")
        readCharacteristic(characteristic)
            .with { _, data ->
                val value = if (data.size() == 2) data.getIntValue(Data.FORMAT_UINT16, 0) else null
                if (value == null || value !in 0x80..0xff) {
                    Log.e(TAG, "GATT PSM read invalid: length=${data.size()}, decoded=${value?.let(::formatPsm) ?: "null"}")
                    failed(BleError.INVALID_PSM)
                } else {
                    Log.d(TAG, "GATT PSM read: length=${data.size()}, decoded=${formatPsm(value)}")
                    Log.d(TAG, "Validated PSM; handing it to CoC connector")
                    found(value)
                }
            }
            .fail { _, status ->
                Log.e(TAG, "GATT PSM read failed: status=0x${status.toString(16)}")
                failed(BleError.PSM_DISCOVERY_FAILED)
            }
            .enqueue()
    }

    override fun onDeviceReady() {
        // The read callback can race with this lifecycle callback. The CoC handoff
        // happens only from the successful characteristic-read callback above.
        Log.d(TAG, "Nordic reports GATT device ready")
    }

    override fun onServicesInvalidated() {
        Log.w(TAG, "GATT services invalidated before CoC setup completed")
        characteristic = null
        failed(BleError.DISCONNECTED)
    }

    private fun formatPsm(value: Int): String = "$value (0x${value.toString(16).padStart(4, '0')})"

    private companion object {
        const val TAG = "BlePsmDiscovery"
    }
}
