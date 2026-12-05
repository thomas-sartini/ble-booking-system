package ch.hslu.blebooking.backend.ticket;

/**
 * Result of one uploaded receipt (docs/api/ble-protocol.md §12.3). The app removes the receipt from its outbox for
 * every status (§11.4).
 */
public enum ReceiptStatus {

	/** Stored now. */
	ACCEPTED,
	/** The same event was already stored, e.g. carried by another courier. */
	DUPLICATE,
	/** Not stored, see {@link ReceiptRejectReason}. */
	REJECTED

}
