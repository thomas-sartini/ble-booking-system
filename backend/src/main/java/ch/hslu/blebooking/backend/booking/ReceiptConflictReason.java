package ch.hslu.blebooking.backend.booking;

/**
 * Why a stored receipt could not be applied to its booking as expected (docs/api/ble-protocol.md §13.2). The receipt
 * is accepted anyway; the reason is stored in receipt.conflict_reason and listed for the admin (§12.4).
 */
public enum ReceiptConflictReason {

	/** CHECK_IN for a booking that the job had already set to NO_SHOW. */
	LATE_SYNC,
	/** CHECK_IN for a cancelled booking. */
	BOOKING_CANCELLED,
	/** CHECK_IN for a booking that is already CHECKED_IN or COMPLETED. */
	ALREADY_STARTED,
	/** Always set on AUTO_END, for admin review. */
	AUTO_END,
	/** CHECK_OUT / AUTO_END before the CHECK_IN receipt of the booking arrived. */
	OUT_OF_ORDER,
	/** CHECK_OUT / AUTO_END after the job completed the booking with MISSING_CHECKOUT. */
	LATE_CHECKOUT,
	/** dkid is not a device of the booking owner. */
	WRONG_DEVICE,
	/** tq = U. */
	UNTRUSTED_TIME

}
