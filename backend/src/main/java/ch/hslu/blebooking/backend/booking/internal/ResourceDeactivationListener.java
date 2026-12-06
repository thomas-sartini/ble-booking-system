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
 * together, and it can report the number to the admin. Bookings that already started (CHECKED_IN) and bookings whose
 * start has passed are not touched.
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
		List<Booking> future = bookingRepository.lockFutureBooked(event.resourceId(), event.at());
		for (Booking booking : future) {
			booking.cancel();
			events.publishEvent(new BookingCancelled(booking.getId()));
		}
		event.reportCancelledBookings(future.size());
		log.info("Cancelled {} future bookings of deactivated resource {}", future.size(), event.resourceId());
	}

}
