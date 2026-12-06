package ch.hslu.blebooking.backend.booking;

import java.util.List;

/**
 * "Use now without a booking" (FR-03.05): a normal booking that starts now. It is checked in with the normal BLE
 * flow afterwards. Errors are thrown as {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 * <p>
 * POST /bookings cannot do this: its start must lie in the future and on the slot grid (D6), so "now" is rejected.
 */
public interface WalkIn {

	/** The durations a walk-in may have, in minutes. */
	List<Integer> DURATIONS = List.of(30, 60, 90, 120);

	/**
	 * Creates a booking in status BOOKED from now (rounded down to the minute) for the given duration and publishes
	 * {@link BookingConfirmed}. Errors in this order, with the codes of POST /bookings: FORBIDDEN (account not
	 * active), VALIDATION_ERROR (duration missing or not one of {@link #DURATIONS}), NOT_FOUND (resource unknown,
	 * inactive or without a window for the role), OUTSIDE_AVAILABILITY (now is not in one of the user's windows, or
	 * the end is after the window's end), BOOKING_OVERLAP.
	 */
	BookingDto create(long resourceId, WalkInRequest request, long userId, String role);

	/** The walk-in that is possible right now; NOT_FOUND like {@link #create}. */
	WalkInOptions options(long resourceId, long userId, String role);

}
