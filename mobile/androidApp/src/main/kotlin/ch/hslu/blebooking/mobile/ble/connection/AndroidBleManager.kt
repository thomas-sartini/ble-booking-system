package ch.hslu.blebooking.mobile.ble.connection

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import ch.hslu.blebooking.mobile.api.ble.BleConnection
import ch.hslu.blebooking.mobile.api.ble.BleConnectionListener
import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.api.ble.BleWriteCallback
import ch.hslu.blebooking.mobile.ble.*
import ch.hslu.blebooking.mobile.ble.common.BlePermissions
import java.util.UUID

/** Native GATT transport only. Never parses messages, tickets, signatures or ciphertext. */
class AndroidBleManager(context: Context) : BleManager {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override fun connect(terminal: Terminal, listener: BleConnectionListener): BleConnection =
        Connection(terminal, listener).also { connection -> main.post { connection.start() } }

    @SuppressLint("MissingPermission")
    private inner class Connection(private val terminal: Terminal, private val listener: BleConnectionListener) : BleConnection {
        private var gatt: BluetoothGatt? = null
        private var rx: BluetoothGattCharacteristic? = null
        private var tx: BluetoothGattCharacteristic? = null
        private var pendingWrite: BleWriteCallback? = null
        private var ready = false
        private var closed = false
        private var writeLimit = 20
        private val setupTimeout = Runnable { finish(BleError.CONNECTION_FAILED) }
        private val writeTimeout = Runnable { finish(BleError.WRITE_FAILED) }

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = dispatch(g) {
                when {
                    status != BluetoothGatt.GATT_SUCCESS -> finish(BleError.CONNECTION_FAILED)
                    newState == BluetoothProfile.STATE_CONNECTED -> {
                        if (!g.requestMtu(BleGattProfile.ANDROID_REQUESTED_MTU)) discover(g)
                    }
                    newState == BluetoothProfile.STATE_DISCONNECTED -> finish(BleError.DISCONNECTED)
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = dispatch(g) {
                if (status == BluetoothGatt.GATT_SUCCESS) writeLimit = (mtu - 3).coerceIn(20, 512)
                discover(g)
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = dispatch(g) {
                if (status != BluetoothGatt.GATT_SUCCESS) { finish(BleError.SERVICE_NOT_FOUND); return@dispatch }
                val service = g.getService(UUID.fromString(BleGattProfile.SERVICE_UUID))
                rx = service?.getCharacteristic(UUID.fromString(BleGattProfile.RX_CHARACTERISTIC_UUID))
                tx = service?.getCharacteristic(UUID.fromString(BleGattProfile.TX_CHARACTERISTIC_UUID))
                val output = tx
                if (rx == null || output == null || rx!!.properties and BluetoothGattCharacteristic.PROPERTY_WRITE == 0 ||
                    output.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0) {
                    finish(BleError.SERVICE_NOT_FOUND); return@dispatch
                }
                val descriptor = output.getDescriptor(CCCD)
                if (descriptor == null || !g.setCharacteristicNotification(output, true)) {
                    finish(BleError.NOTIFICATION_SETUP_FAILED); return@dispatch
                }
                val started = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(descriptor)
                }
                if (!started) finish(BleError.NOTIFICATION_SETUP_FAILED)
            }

            override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = dispatch(g) {
                if (descriptor.uuid != CCCD || descriptor.characteristic.uuid != tx?.uuid || ready) return@dispatch
                if (status != BluetoothGatt.GATT_SUCCESS) { finish(BleError.NOTIFICATION_SETUP_FAILED); return@dispatch }
                ready = true
                main.removeCallbacks(setupTimeout)
                listener.onReady(writeLimit)
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = dispatch(g) {
                if (characteristic.uuid != rx?.uuid) return@dispatch
                if (status != BluetoothGatt.GATT_SUCCESS) { finish(BleError.WRITE_FAILED); return@dispatch }
                main.removeCallbacks(writeTimeout)
                val write = pendingWrite
                pendingWrite = null
                write?.onComplete(null)
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                packet(g, characteristic, value.copyOf())
            }

            @Deprecated("Used on Android versions below API 33")
            override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val value = characteristic.value?.copyOf() ?: return
                packet(g, characteristic, value)
            }
        }

        fun start() {
            if (closed) return
            if (!BlePermissions.hasPermissions(context)) { finish(BleError.PERMISSION_DENIED); return }
            try {
                val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null || !adapter.isEnabled) { finish(BleError.UNAVAILABLE); return }
                if (!BluetoothAdapter.checkBluetoothAddress(terminal.deviceRef)) { finish(BleError.DEVICE_NOT_FOUND); return }
                main.postDelayed(setupTimeout, 10_000)
                gatt = adapter.getRemoteDevice(terminal.deviceRef).connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                if (gatt == null) finish(BleError.CONNECTION_FAILED)
            } catch (_: SecurityException) { finish(BleError.PERMISSION_DENIED)
            } catch (_: RuntimeException) { finish(BleError.CONNECTION_FAILED) }
        }

        private fun discover(g: BluetoothGatt) {
            if (!g.discoverServices()) finish(BleError.SERVICE_NOT_FOUND)
        }

        private fun dispatch(g: BluetoothGatt, action: () -> Unit) {
            main.post {
                if (closed || g !== gatt) return@post
                try { action()
                } catch (_: SecurityException) { finish(BleError.PERMISSION_DENIED)
                } catch (_: RuntimeException) { finish(BleError.CONNECTION_FAILED) }
            }
        }

        private fun packet(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) = dispatch(g) {
            if (characteristic.uuid == tx?.uuid) listener.onPacketReceived(value)
        }

        override fun writePacket(packet: ByteArray, callback: BleWriteCallback) {
            val snapshot = packet.copyOf()
            main.post {
                val connection = gatt
                val input = rx
                if (closed || !ready || connection == null || input == null || pendingWrite != null ||
                    snapshot.isEmpty() || snapshot.size > writeLimit) {
                    callback.onComplete(BleError.WRITE_FAILED); return@post
                }
                pendingWrite = callback
                main.postDelayed(writeTimeout, 10_000)
                try {
                    val started = if (Build.VERSION.SDK_INT >= 33) {
                        connection.writeCharacteristic(input, snapshot, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                    } else {
                        input.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        @Suppress("DEPRECATION")
                        input.value = snapshot
                        @Suppress("DEPRECATION")
                        connection.writeCharacteristic(input)
                    }
                    if (!started) finish(BleError.WRITE_FAILED)
                } catch (_: SecurityException) { finish(BleError.PERMISSION_DENIED)
                } catch (_: RuntimeException) { finish(BleError.WRITE_FAILED) }
            }
        }

        override fun close() { main.post { finish(null) } }

        private fun finish(error: BleError?) {
            if (closed) return
            closed = true
            ready = false
            main.removeCallbacks(setupTimeout)
            main.removeCallbacks(writeTimeout)
            val connection = gatt
            gatt = null
            try { connection?.disconnect() } catch (_: RuntimeException) { /* Adapter/permission changed. */ }
            try { connection?.close() } catch (_: RuntimeException) { /* Already closed. */ }
            val write = pendingWrite
            pendingWrite = null
            rx = null
            tx = null
            try { write?.onComplete(error ?: BleError.DISCONNECTED) } finally { listener.onClosed(error) }
        }
    }

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
