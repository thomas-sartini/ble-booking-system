package ch.hslu.blebooking.backend.booking;

/**
 * Why a booking became {@link BookingStatus#COMPLETED} (docs/api/ble-protocol.md §13.2, §13.3). Stored in
 * booking.end_reason together with the actual end.
 */
public enum BookingEndReason {

	/** A CHECK_OUT receipt of the terminal. */
	CHECK_OUT,
	/** An AUTO_END receipt: the terminal ended the loan itself (§10.4). */
	AUTO_END,
	/** No end receipt until end + 24 h; the scheduled job used the booked end. */
	MISSING_CHECKOUT

}
