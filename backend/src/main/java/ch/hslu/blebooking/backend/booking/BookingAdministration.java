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

}
