package ch.hslu.blebooking.mobile.ble.connection

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import ch.hslu.blebooking.mobile.api.ble.*
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal
import ch.hslu.blebooking.mobile.ble.common.BlePermissions
import okio.buffer
import okio.sink
import okio.source
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.bouncycastle.tls.TlsClientProtocol
import java.io.Closeable
import java.io.EOFException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

/**
 * Optional Android adapter; deliberately not registered in DI or used by the UI yet.
 * Nordic discovers the PSM, Android opens CoC, Bouncy Castle provides TLS, Okio carries records.
 * No HELLO, ticket, device proof or booking workflow is implemented here.
 */
class AndroidBleManager(context: Context) : BleManager {
    private companion object {
        const val TAG = "AndroidBleManager"
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override fun connect(
        terminal: Terminal,
        terminalPublicKey: String,
        listener: BleConnectionListener
    ): BleConnection = Connection(terminal, terminalPublicKey, listener).also { connection ->
        main.post { connection.start() }
    }

    @SuppressLint("MissingPermission")
    private inner class Connection(
        private val terminal: Terminal,
        private val terminalPublicKey: String,
        private val listener: BleConnectionListener
    ) : BleConnection {
        // One reader, one writer, one watchdog. No I/O runs on the callback/UI thread.
        private val workers = ScheduledThreadPoolExecutor(3).apply { removeOnCancelPolicy = true }
        private val resourceLock = Any()
        @Volatile private var closed = false
        private var socket: BluetoothSocket? = null
        private var discovery: PsmDiscovery? = null
        private var records: JsonRecordStream? = null
        private var setupDeadline: Closeable? = null
        private var pending: Send? = null
        private var opening = false

        fun start() {
            if (closed) return
            try {
                if (!BlePermissions.hasPermissions(appContext)) {
                    finish(BleError.PERMISSION_DENIED)
                    return
                }
                val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    finish(BleError.UNAVAILABLE)
                    return
                }
                if (!BluetoothAdapter.checkBluetoothAddress(terminal.deviceRef)) {
                    finish(BleError.DEVICE_NOT_FOUND)
                    return
                }
                val client = PinnedTlsClient(terminalPublicKey) // Reject an invalid pin before opening BLE.
                val device = adapter.getRemoteDevice(terminal.deviceRef)
                Log.d(TAG, "Starting GATT/PSM discovery; timeout=10000ms")
                // Nordic has its own 10 s GATT operation timeout; this watchdog bounds discovery too.
                setupDeadline = timeout(12_000, BleError.PSM_DISCOVERY_TIMEOUT)
                discovery = PsmDiscovery(appContext,
                    found = { psm ->
                        Log.d(TAG, "GATT supplied PSM ${psm} (0x${psm.toString(16).padStart(4, '0')}); scheduling CoC open")
                        main.post { openChannel(device, psm, client) }
                    },
                    failed = { error ->
                        Log.e(TAG, "GATT/PSM discovery failed: $error")
                        fail(error)
                    }
                ).also {
                    it.connect(device).useAutoConnect(false).timeout(10_000)
                        .fail { _, status ->
                            Log.e(TAG, "Nordic GATT connect/discovery failed: status=0x${status.toString(16)}")
                            fail(BleError.GATT_DISCOVERY_FAILED)
                        }.enqueue()
                }
            } catch (error: Exception) {
                finish(error.transportError(BleError.CONNECTION_FAILED))
            }
        }

        private fun openChannel(device: BluetoothDevice, psm: Int, client: PinnedTlsClient) {
            if (closed || opening) return
            opening = true
            setupDeadline?.close()
            setupDeadline = timeout(10_000, BleError.L2CAP_CONNECT_TIMEOUT)
            workers.execute {
                var tls: TlsClientProtocol? = null
                var stageError = BleError.CHANNEL_OPEN_FAILED
                var stage = "L2CAP_SOCKET_CREATE"
                try {
                    Log.d(TAG, "Creating insecure LE L2CAP CoC socket for PSM ${psm} (0x${psm.toString(16).padStart(4, '0')})")
                    val channel = device.createInsecureL2capChannel(psm)
                    Log.d(TAG, "L2CAP CoC socket created; starting BluetoothSocket.connect()")
                    synchronized(resourceLock) {
                        if (closed) { channel.close(); return@execute }
                        socket = channel
                    }
                    stage = "L2CAP_CONNECT"
                    val connectStartedAt = SystemClock.elapsedRealtime()
                    channel.connect()
                    Log.d(TAG, "BluetoothSocket.connect() succeeded in ${SystemClock.elapsedRealtime() - connectStartedAt}ms")
                    val cocDeadline = setupDeadline
                    cocDeadline?.close()
                    if (closed) return@execute
                    // Separate deadline: TLS cannot hang indefinitely on a silent peer.
                    val handshakeDeadline = timeout(10_000, BleError.TLS_HANDSHAKE_TIMEOUT)
                    stage = "TLS_HANDSHAKE"
                    stageError = BleError.TLS_HANDSHAKE_FAILED
                    tls = TlsClientProtocol(channel.inputStream, channel.outputStream)
                    val handshakeStartedAt = SystemClock.elapsedRealtime()
                    Log.d(TAG, "TLS handshake starting; profile=TLS_12_ONLY, proofBinding=NO_EXPORTER")
                    try { tls.connect(client) } finally { handshakeDeadline.close() }
                    Log.d(TAG, "TLS handshake succeeded in ${SystemClock.elapsedRealtime() - handshakeStartedAt}ms; version=TLS_12")
                    if (closed) return@execute
                    val stream = JsonRecordStream(tls.inputStream.source().buffer(), tls.outputStream.sink().buffer())
                    deliver {
                        records = stream
                        listener.onReady()
                    }
                    stageError = BleError.READ_FAILED
                    while (!closed) {
                        val message = stream.read {
                            val deadline = timeout(2_000, BleError.MESSAGE_READ_TIMEOUT)
                            Closeable { deadline.close() }
                        }
                        Log.d(TAG, "Received BLE message type=${messageType(message)}")
                        // Backpressure: at most one delivered record waits for the callback thread.
                        deliver { listener.onMessageReceived(message) }
                    }
                } catch (error: Exception) {
                    if (!closed) {
                        val mappedError = error.transportError(if (error is EOFException) BleError.DISCONNECTED else stageError)
                        Log.e(TAG, "$stage failed; mappedError=$mappedError, exception=${error.javaClass.simpleName}")
                        fail(mappedError)
                    }
                } finally {
                    // Socket closure unblocks TLS reads/writes before cleanup; no retained TLS sessions.
                    synchronized(resourceLock) { runCatching { socket?.close() }; socket = null }
                    runCatching { tls?.close() }
                }
            }
        }

        override fun sendMessage(json: String, callback: BleWriteCallback) {
            main.post {
                val stream = records
                if (closed || stream == null || pending != null) {
                    callback.onComplete(BleError.INVALID_STATE)
                    return@post
                }
                val body = try { JsonRecordStream.validate(json) } catch (_: BleTransportFailure) {
                    callback.onComplete(BleError.INVALID_MESSAGE)
                    return@post
                }
                Log.d(TAG, "Sending BLE message type=${messageType(json)}")
                val send = Send(callback)
                pending = send
                send.deadline = timeout(10_000, BleError.MESSAGE_WRITE_TIMEOUT)
                workers.execute {
                    try {
                        stream.write(body)
                        main.post {
                            if (!closed && pending === send) {
                                pending = null
                                send.deadline?.close()
                                callback.onComplete(null)
                            }
                        }
                    } catch (error: Exception) { fail(error.transportError(BleError.WRITE_FAILED)) }
                }
            }
        }

        override fun close() { main.post { finish(null) } }

        private fun messageType(json: String): String = runCatching {
            val message = Json.parseToJsonElement(json) as? JsonObject
            val type = (message?.get("t") as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (type == "ERROR") {
                val code = (message?.get("code") as? JsonPrimitive)?.takeIf { it.isString }?.content
                "ERROR code=${code?.takeIf { it.matches(Regex("[A-Z][A-Z0-9_]{0,31}")) } ?: "UNKNOWN"}"
            } else type
        }.getOrNull() ?: "INVALID"

        private fun fail(error: BleError) { main.post { finish(error) } }

        private fun timeout(millis: Long, error: BleError): Closeable {
            val cancelled = AtomicBoolean(false)
            val future = workers.schedule({
                main.post { if (!cancelled.get()) finish(error) }
            }, millis, TimeUnit.MILLISECONDS)
            return Closeable { cancelled.set(true); future.cancel(false) }
        }

        private fun deliver(action: () -> Unit) {
            val delivered = CountDownLatch(1)
            main.post {
                try { if (!closed) action() } finally { delivered.countDown() }
            }
            delivered.await()
        }

        /** Main-thread state machine: one terminal event, pending completion first. */
        private fun finish(error: BleError?) {
            if (closed) return
            Log.d(TAG, "Closing native BLE connection; error=$error")
            synchronized(resourceLock) {
                closed = true
                runCatching { socket?.close() }
                socket = null
            }
            setupDeadline?.close()
            records = null
            runCatching { discovery?.close() }
            discovery = null
            workers.shutdownNow()
            val send = pending
            pending = null
            send?.deadline?.close()
            try { send?.callback?.onComplete(error ?: BleError.DISCONNECTED) }
            finally { listener.onClosed(error) }
        }
    }

    private class Send(val callback: BleWriteCallback) {
        var deadline: Closeable? = null
    }
}
