package ch.hslu.blebooking.backend.ticket;

/**
 * Why an uploaded receipt was rejected (docs/api/ble-protocol.md §12.3, §13.1).
 */
public enum ReceiptRejectReason {

	/** No terminal with this {@code tid}. */
	UNKNOWN_TERMINAL,
	/** The terminal is REMOVED (§15.2). */
	TERMINAL_REMOVED,
	/** {@code sig} is malformed or not a signature of the terminal over the {@code RCPT} string. */
	INVALID_SIGNATURE,
	/** Format (§9.6), {@code rid} is not the terminal's resource, or {@code bid} is not a booking. */
	INVALID_RECEIPT,
	/** The terminal's event with this {@code en} is already stored with different content. */
	EVENT_CONFLICT

}
