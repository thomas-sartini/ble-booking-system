package ch.hslu.blebooking.mobile.api.ble

/** Handle for one connection attempt, never reused after closure. */
interface BleConnection {
    /**
     * Writes one already-framed packet to RX WITH response; native code does not split it.
     * Core submits at most one write at a time and only after onReady, respecting the reported
     * payload limit (including framing bytes). Invalid calls report WRITE_FAILED through callback.
     * Completion means GATT acknowledgement, NOT terminal authorization or application success.
     * Exactly one completion per call, including a pending write interrupted by close/disconnect.
     * Notifications may arrive before write completion and must not be discarded or delayed for it.
     */
    fun writePacket(packet: ByteArray, callback: BleWriteCallback)

    /**
     * Idempotent cancellation/closure, valid even before onReady. Releases native resources.
     * Completes any pending write with an error before delivering the final onClosed event.
     */
    fun close()
}
