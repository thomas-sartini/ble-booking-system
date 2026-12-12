package ch.hslu.blebooking.backend.booking.internal;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import ch.hslu.blebooking.backend.booking.BookingCancelled;
import ch.hslu.blebooking.backend.resource.ResourceDeactivated;

/**
 * Cancels the future BOOKED bookings of a resource that was set INACTIVE (FR-03.02). A plain, synchronous listener on
 * purpose: it runs in the transaction of the status change, so the cancellations and the new status are committed
 * together, and it can report the number to the admin. Only bookings that can still be changed are cancelled: BOOKED
 * with {@code start > now + }{@link BookingRules#CHANGE_CUTOFF}, the same deadline as for the owner's and the admin's
 * cancellation (D12). Bookings whose check-in window has opened stay BOOKED and run normally, because a ticket may
 * already have been issued and redeemed offline at the terminal. CHECKED_IN bookings are not touched either.
 * <p>
 * Every cancelled booking gets a {@link BookingCancelled}, so the owner receives the normal cancellation mail after
 * the commit (FR-07.01).
 */
@Service
class ResourceDeactivationListener {

	private static final Logger log = LoggerFactory.getLogger(ResourceDeactivationListener.class);

	private final BookingRepository bookingRepository;
	private final ApplicationEventPublisher events;

	ResourceDeactivationListener(BookingRepository bookingRepository, ApplicationEventPublisher events) {
		this.bookingRepository = bookingRepository;
		this.events = events;
	}

	@EventListener
	void on(ResourceDeactivated event) {
		List<Booking> future = bookingRepository.lockFutureBooked(event.resourceId(),
				event.at().plus(BookingRules.CHANGE_CUTOFF));
		for (Booking booking : future) {
			booking.cancel();
			events.publishEvent(new BookingCancelled(booking.getId()));
		}
		event.reportCancelledBookings(future.size());
		log.info("Cancelled {} future bookings of deactivated resource {}", future.size(), event.resourceId());
	}

}
