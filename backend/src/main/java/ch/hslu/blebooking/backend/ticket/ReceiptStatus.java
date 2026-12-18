package ch.hslu.blebooking.backend.ticket;

/**
 * Result of one uploaded receipt (docs/specs/api/rest-api.md). The app removes the receipt from its outbox for
 * every status.
 */
public enum ReceiptStatus {

	/** Stored now. */
	ACCEPTED,
	/** The same event was already stored, e.g. carried by another courier. */
	DUPLICATE,
	/** Not stored, see {@link ReceiptRejectReason}. */
	REJECTED

}
