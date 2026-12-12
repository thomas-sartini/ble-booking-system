package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.booking.BookingCancelled;
import ch.hslu.blebooking.backend.booking.BookingStatus;

/**
 * Cancelling a booking, shared by the owner (DELETE /bookings/{id}) and admins (POST /admin/bookings/{id}/cancel,
 * #225), so both follow the same rules (D12) and publish the same event.
 */
@Component
class BookingCancellation {

	private final BookingRules rules;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	BookingCancellation(BookingRules rules, ApplicationEventPublisher events, Clock clock) {
		this.rules = rules;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * Cancels a booking the caller has locked (findForUpdate / lockById), so concurrent cancellations are serialised
	 * and only one of them publishes {@link BookingCancelled}. Must run in the caller's transaction.
	 *
	 * @return {@code true} if the booking was cancelled now, {@code false} if it was already CANCELLED (idempotent:
	 *         no change, no event)
	 * @throws ch.hslu.blebooking.backend.common.error.ApiException {@code INVALID_STATUS} or
	 *         {@code CHANGE_WINDOW_CLOSED}, see {@link BookingRules#requireChangeable}
	 */
	boolean cancelLocked(Booking booking) {
		if (booking.getStatus() == BookingStatus.CANCELLED) {
			return false;
		}
		rules.requireChangeable(booking, clock.instant());
		booking.cancel();
		events.publishEvent(new BookingCancelled(booking.getId()));
		return true;
	}

}
