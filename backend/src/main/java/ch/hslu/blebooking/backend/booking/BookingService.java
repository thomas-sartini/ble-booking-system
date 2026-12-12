package ch.hslu.blebooking.backend.booking;

import java.util.List;
import java.util.Optional;

/**
 * Public API for creating, reading, extending and cancelling the current user's bookings (contract §4).
 * Errors are thrown as {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 */
public interface BookingService {

	/**
	 * Creates a booking in status BOOKED and publishes {@link BookingConfirmed}.
	 * Errors in the order of the contract: FORBIDDEN, VALIDATION_ERROR, NOT_FOUND, VALIDATION_ERROR (slot grid),
	 * OUTSIDE_AVAILABILITY, BOOKING_OVERLAP.
	 */
	BookingDto create(CreateBookingRequest request, long userId, String role);

	/**
	 * The user's bookings.
	 * @param scope "upcoming", "past" or "all"; anything else is a VALIDATION_ERROR
	 */
	List<BookingDto> list(long userId, String scope);

	/** One of the user's bookings, NOT_FOUND if unknown or owned by someone else. */
	BookingDto get(long bookingId, long userId);

	/**
	 * Moves the end of one of the user's bookings to a later time (#222) and recomputes the locked price. The new
	 * interval must pass the same checks as {@link #create}. Errors in this order: FORBIDDEN, VALIDATION_ERROR (end
	 * missing), NOT_FOUND (unknown or not owned), INVALID_STATUS (not BOOKED), CHANGE_WINDOW_CLOSED (now ≥ start −
	 * 10 min), VALIDATION_ERROR (end not after the current end, duration, slot grid), NOT_FOUND (resource not visible
	 * or inactive), OUTSIDE_AVAILABILITY, BOOKING_OVERLAP.
	 */
	BookingDto extend(long bookingId, ExtendBookingRequest request, long userId, String role);

	/**
	 * Cancels one of the user's bookings and publishes {@link BookingCancelled}. Does nothing if it is
	 * already CANCELLED. NOT_FOUND if unknown or not owned, INVALID_STATUS if not BOOKED, CHANGE_WINDOW_CLOSED if
	 * the check-in window (start − 10 min) has opened (D12).
	 */
	void cancel(long bookingId, long userId);

	/**
	 * Any booking by id, without ownership check. Only for other modules such as notifications, which act on
	 * behalf of the owner; never use it for user-facing endpoints (D13).
	 */
	Optional<OwnedBooking> findById(long bookingId);

}
