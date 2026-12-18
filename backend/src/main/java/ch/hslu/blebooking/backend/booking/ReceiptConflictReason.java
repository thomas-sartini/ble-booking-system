package ch.hslu.blebooking.backend.booking;

/**
 * Why a stored receipt could not be applied to its booking as expected (docs/specs/ble/recovery-and-sync.md). The
 * receipt
 * is accepted anyway; the reason is stored in receipt.conflict_reason and listed for the admin.
 * <p>
 * One reason per receipt. When several apply, the first of these wins: WRONG_DEVICE (the receipt is not applied), the
 * booking-state reason, AUTO_END, UNTRUSTED_TIME. Nothing is lost: event type and time quality stay in the receipt's
 * own columns.
 */
public enum ReceiptConflictReason {

	/** CHECK_IN for a booking that the job had already set to NO_SHOW. */
	LATE_SYNC,
	/** CHECK_IN (or an end receipt) for a cancelled booking. */
	BOOKING_CANCELLED,
	/** CHECK_IN for a booking that is already CHECKED_IN or COMPLETED. */
	ALREADY_STARTED,
	/** Always set on AUTO_END, for admin review. */
	AUTO_END,
	/** CHECK_OUT / AUTO_END before the CHECK_IN receipt of the booking arrived. */
	OUT_OF_ORDER,
	/** CHECK_OUT / AUTO_END after the job completed the booking with MISSING_CHECKOUT. */
	LATE_CHECKOUT,
	/**
	 * CHECK_OUT / AUTO_END for a booking that an earlier end receipt already completed. Not in the table of the
	 * specification, which
	 * has no row for a second end event; the booking stays as it is.
	 */
	ALREADY_ENDED,
	/** dkid is not a device of the booking owner. */
	WRONG_DEVICE,
	/** tq = U. */
	UNTRUSTED_TIME

}
