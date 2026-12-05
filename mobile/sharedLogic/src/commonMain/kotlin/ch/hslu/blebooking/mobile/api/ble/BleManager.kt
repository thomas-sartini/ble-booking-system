package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.api.main.MobileCoreFactory
import ch.hslu.blebooking.mobile.ble.BleGattProfile
import ch.hslu.blebooking.mobile.ble.Terminal

/**
 * Native BLE packet transport injected into MobileCoreFactory. Scanning and OS permission
 * prompts remain native. Protocol messages, framing, encryption and authorization belong to core.
 *
 * Implementations use [BleGattProfile], resolve the scan reference, connect, discover RX/TX,
 * configure payload capacity and enable TX notifications before reporting onReady.
 * No pairing/bonding is required by the application protocol.
 *
 * Methods are non-blocking. Native implementations marshal OS calls to their platform queue.
 * Callbacks for a connection must be serialized, ordered and deferred until connect returns.
 * Byte arrays cross the boundary as snapshots; neither side may subsequently mutate them.
 */
interface BleManager {
    /**
     * Returns a handle immediately, including while connecting. Failures are delivered through
     * onClosed, not thrown. The listener must be installed before native operations can emit data.
     */
    fun connect(terminal: Terminal, listener: BleConnectionListener): BleConnection
}
