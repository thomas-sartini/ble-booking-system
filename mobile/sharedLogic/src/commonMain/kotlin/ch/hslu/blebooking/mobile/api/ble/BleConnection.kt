package ch.hslu.blebooking.mobile.api.ble

/** One secure connection attempt; never reused after closure. */
interface BleConnection {
    /**
     * Sends one compact JSON object without delimiters, only after onReady.
     * Adapter validates object syntax, no BOM/raw CR/LF, and the 2048-byte UTF-8 body limit;
     * adds RFC 7464 RS + body + LF inside TLS and handles partial writes/backpressure.
     * Core submits at most one send at a time. Invalid input/state or a concurrent send
     * completes with an error without sending it. Do not buffer unbounded work.
     * Exactly one deferred completion per call, including cancellation. Success means the
     * entire record was written through TLS, not peer receipt or authorization.
     * Incoming messages may precede completion and must be delivered independently.
     */
    fun sendMessage(json: String, callback: BleWriteCallback)

    /**
     * Idempotent cancellation, including during setup. Releases CoC/TLS resources and secrets.
     * Completes pending sends with an error before the final onClosed event.
     */
    fun close()
}
