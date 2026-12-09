package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.communication.ble.model.BleError

/** Implemented by core; receives authenticated application records, never transport fragments. */
interface BleConnectionListener {
    /**
     * Once, after CoC and authenticated TLS 1.2 with Extended Master Secret are ready.
     * No application data before this event. Core next exchanges HELLO v4 and validates
     * tid/rid before sending tickets, proofs or synchronization data. The terminal profile
     * uses no TLS exporter; proof channel binding is the literal "-".
     */
    fun onReady()

    /**
     * One decrypted JSON object without delimiters, only after onReady. Adapter reconstructs
     * arbitrary stream reads with strict RFC 7464 (RS + compact JSON + LF), enforcing the
     * 2048-byte UTF-8 body limit before unbounded allocation. Close on malformed delimiters,
     * UTF-8/JSON, BOM, raw CR/LF, oversize or incomplete record 2 s after RS.
     * Adapter validates syntax only; core validates message fields and protocol state.
     */
    fun onMessageReceived(json: String)

    /**
     * Exactly once, including setup failure; null only for requested local closure.
     * Pending send completions precede this event; no later listener events are delivered.
     * Unexpected EOF is an error, including when interrupting a partial record.
     */
    fun onClosed(error: BleError?)
}
