package ch.hslu.blebooking.backend.ticket;

/**
 * Why an uploaded receipt was rejected (docs/specs/api/rest-api.md).
 */
public enum ReceiptRejectReason {

	/** No terminal with this {@code tid}. */
	UNKNOWN_TERMINAL,
	/** The terminal is REMOVED. */
	TERMINAL_REMOVED,
	/** {@code sig} is malformed or not a signature of the terminal over the {@code RCPT} string. */
	INVALID_SIGNATURE,
	/** Format, {@code rid} is not the terminal's resource, or {@code bid} is not a booking. */
	INVALID_RECEIPT,
	/** The terminal's event with this {@code en} is already stored with different content. */
	EVENT_CONFLICT

}
