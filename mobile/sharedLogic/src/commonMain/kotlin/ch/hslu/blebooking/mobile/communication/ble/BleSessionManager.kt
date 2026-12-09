package ch.hslu.blebooking.mobile.communication.ble

import ch.hslu.blebooking.mobile.communication.ble.model.BleConnectionException
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal

import ch.hslu.blebooking.mobile.api.ble.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Core-side lifetime of one secure native connection. Knows no tickets or booking messages.
 * AccessService owns orchestration; the native adapter owns PSM, CoC and TLS.
 * Instances are valid only inside withConnection and must never be retained afterwards.
 */
internal class BleSessionManager private constructor(
    private val connection: BleConnection,
    private val messages: Channel<String>
) {
    private val writes = Mutex()

    /** One write at a time; completion is transport completion, not application authorization. */
    suspend fun sendMessage(json: String) = writes.withLock {
        currentCoroutineContext().ensureActive()
        suspendCancellableCoroutine<Unit> { continuation ->
            continuation.invokeOnCancellation { connection.close() }
            connection.sendMessage(json, object : BleWriteCallback {
                override fun onComplete(error: BleError?) {
                    if (error == null) continuation.resume(Unit)
                    else continuation.resumeWithException(BleConnectionException(error))
                }
            })
        }
    }

    /** Single protocol consumer. A reply arriving before write completion is retained. */
    suspend fun receiveMessage(): String = messages.receive()

    companion object {
        /**
         * Opens through BleManager and waits for authenticated onReady before invoking block.
         * Native failures cancel the active block. Success, failure and cancellation all close
         * the native handle. No HELLO or other application message is sent automatically.
         */
        suspend fun <T> withConnection(
            manager: BleManager,
            terminal: Terminal,
            terminalPublicKey: String,
            block: suspend (BleSessionManager) -> T
        ): T = coroutineScope {
            ensureActive()
            val events = Channel<Event>(8)
            val messages = Channel<String>(8)
            val ready = CompletableDeferred<Unit>()
            val listener = object : BleConnectionListener {
                private fun publish(event: Event) {
                    val result = events.trySend(event)
                    if (result.isFailure && !result.isClosed) {
                        events.close(BleConnectionException(BleError.INVALID_STATE))
                    }
                }
                override fun onReady() = publish(Event.Ready)
                override fun onMessageReceived(json: String) = publish(Event.Message(json))
                override fun onClosed(error: BleError?) = publish(Event.Closed(error))
            }
            val connection = manager.connect(terminal, terminalPublicKey, listener)
            // Serialize native events in the caller's coroutine context, not on a native callback.
            val monitor = launch {
                var isReady = false
                for (event in events) when (event) {
                    Event.Ready -> {
                        if (isReady) throw BleConnectionException(BleError.INVALID_STATE)
                        isReady = true
                        ready.complete(Unit)
                    }
                    is Event.Message -> {
                        if (!isReady || !messages.trySend(event.json).isSuccess) {
                            throw BleConnectionException(BleError.INVALID_STATE)
                        }
                    }
                    is Event.Closed -> throw BleConnectionException(event.error ?: BleError.DISCONNECTED)
                }
            }
            try {
                // Native setup has separate 10 s phases; this also bounds a silent/broken adapter.
                withTimeoutOrNull(35_000) { ready.await() }
                    ?: throw BleConnectionException(BleError.SESSION_SETUP_TIMEOUT)
                block(BleSessionManager(connection, messages))
            } finally {
                monitor.cancel()
                events.cancel()
                messages.cancel()
                connection.close()
            }
        }

    }

    private sealed interface Event {
        data object Ready : Event
        data class Message(val json: String) : Event
        data class Closed(val error: BleError?) : Event
    }
}
