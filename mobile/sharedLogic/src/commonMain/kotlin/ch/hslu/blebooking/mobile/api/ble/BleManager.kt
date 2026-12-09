package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.communication.ble.model.TerminalBleProfile
import ch.hslu.blebooking.mobile.communication.ble.model.Terminal

/**
 * Secure message transport implemented on Android/iOS. Scanning and permissions remain native.
 * Core owns JSON schemas, HELLO/ID checks, device proofs and authorization flows.
 * Implementations read the dynamic PSM using [TerminalBleProfile], open CoC without pairing,
 * and authenticate TLS 1.2 with the supplied terminal key. Libraries own segmentation, flow control
 * and TLS; no custom cryptography. Adapter owns partial I/O and strict RFC 7464 records.
 * Neither BLE packets nor raw TLS bytes cross this API.
 *
 * Methods are non-blocking. Native OS calls run on the appropriate platform queue.
 * All listener/write callbacks for a connection are serialized, ordered and deferred (never
 * inline from API calls); initial callbacks occur after connect returns. Setup has bounded
 * timeouts, with 10 s each for BLE connection and CoC opening.
 */
interface BleManager {
    /**
     * Returns a handle immediately, including during setup. Install listener before native I/O.
     * Failures, including an invalid terminal public key, use onClosed rather than throwing.
     */
    fun connect(
        terminal: Terminal,
        terminalPublicKey: String,
        listener: BleConnectionListener
    ): BleConnection
}
