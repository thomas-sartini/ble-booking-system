package ch.hslu.blebooking.mobile.api.ble

import ch.hslu.blebooking.mobile.ble.BleError

/** Implemented by core; native Android/iOS code forwards events without interpreting packets. */
interface BleConnectionListener {
    /**
     * Emitted once after service/characteristics are found and TX notifications are confirmed.
     * Android reports the negotiated ATT MTU minus 3; iOS reports its with-response write limit.
     * This is transport readiness, not an authenticated secure channel.
     * The capacity must remain safe for this connection; close if it can no longer be honoured.
     */
    fun onReady(maxWritePayloadBytes: Int)

    /** One TX notification, as raw packet bytes; no JSON decoding, reassembly or decryption. */
    fun onPacketReceived(packet: ByteArray)

    /**
     * Exactly once, including connection setup failure; null means requested local closure.
     * Pending write completion precedes this event. No later connection events are delivered.
     */
    fun onClosed(error: BleError?)
}
