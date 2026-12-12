package ch.hslu.blebooking.backend.booking;

import ch.hslu.blebooking.backend.common.paging.PageResult;

/**
 * Bookings of all users for admins (FR-04.05). Only for admins; the controller enforces the role. Normal users only
 * see their own bookings through {@link BookingService}.
 */
public interface BookingAdministration {

	/**
	 * Matching bookings, latest start first. {@code VALIDATION_ERROR} for an invalid page or size (see
	 * {@link ch.hslu.blebooking.backend.common.paging.Paging}) or {@code from} after {@code to}.
	 */
	PageResult<AdminBookingDto> search(AdminBookingFilter filter, int page, int size);

	/**
	 * Cancels any user's booking (#225) with the same rules as {@link BookingService#cancel}: publishes
	 * {@link BookingCancelled} (mail to the owner) and audits {@code BOOKING_CANCELLED_BY_ADMIN}. Does nothing if it
	 * is already CANCELLED. NOT_FOUND if unknown, INVALID_STATUS if not BOOKED, CHANGE_WINDOW_CLOSED if the
	 * check-in window (start − 10 min) has opened.
	 */
	void cancel(long bookingId, long adminUserId);

}
