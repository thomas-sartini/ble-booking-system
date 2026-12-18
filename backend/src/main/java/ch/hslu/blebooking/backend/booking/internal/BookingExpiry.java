package ch.hslu.blebooking.backend.booking.internal;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingStatus;

/**
 * Ends one overdue booking (docs/api/ble-protocol.md §13.3, D-S7), in its own transaction:
 * <ul>
 * <li>BOOKED and {@code now > end} → NO_SHOW;</li>
 * <li>CHECKED_IN and {@code now > end + 24 h} → COMPLETED, {@code actual_end = end}, MISSING_CHECKOUT.</li>
 * </ul>
 * The booking row is locked and its status read again under the lock, so a receipt applied at the same time (it
 * locks the same row, {@link ReceiptStore}) either comes first and the job leaves the booking alone, or comes second
 * and sees the new status (LATE_SYNC / LATE_CHECKOUT, §13.2). BookingFinished is published in the same transaction,
 * so it exists exactly when the transition was committed.
 * <p>
 * Audited by the system (no actor, FR-07.03) as BOOKING_NO_SHOW or BOOKING_MISSING_CHECKOUT (bookingId, ownerId).
 */
@Service
class BookingExpiry {

	/** A checked-in booking is completed this long after its end without an end receipt (D-S7). */
	static final Duration MISSING_CHECKOUT_AFTER = Duration.ofHours(24);

	private static final Logger log = LoggerFactory.getLogger(BookingExpiry.class);

	private final BookingRepository bookings;
	private final ApplicationEventPublisher events;
	private final AuditTrail audit;

	BookingExpiry(BookingRepository bookings, ApplicationEventPublisher events, AuditTrail audit) {
		this.bookings = bookings;
		this.events = events;
		this.audit = audit;
	}

	/** @return whether the booking changed */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public boolean expire(long bookingId, Instant now) {
		Booking booking = bookings.lockById(bookingId).orElse(null);
		if (booking == null) {
			return false;
		}
		Instant end = booking.getEndTime();
		String action;
		if (booking.getStatus() == BookingStatus.BOOKED && now.isAfter(end)) {
			booking.markNoShow();
			action = "BOOKING_NO_SHOW";
			log.info("Booking {} is a no-show", bookingId);
		}
		else if (booking.getStatus() == BookingStatus.CHECKED_IN && now.isAfter(end.plus(MISSING_CHECKOUT_AFTER))) {
			booking.complete(end, BookingEndReason.MISSING_CHECKOUT);
			action = "BOOKING_MISSING_CHECKOUT";
			log.info("Booking {} completed without check-out", bookingId);
		}
		else {
			return false;
		}
		audit.record(new AuditEntry(null, action, "BOOKING", bookingId, AuditOutcome.SUCCESS,
				Map.of("bookingId", bookingId, "ownerId", booking.getUserId())));
		events.publishEvent(new BookingFinished(booking.getId(), booking.getStatus(), booking.getActualStart(),
				booking.getActualEnd(), booking.getEndReason()));
		return true;
	}

}
