package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import ch.hslu.blebooking.backend.booking.BookingStatus;

/**
 * One run of the booking expiry job (docs/specs/ble/recovery-and-sync.md). Finds overdue bookings and ends each one
 * in its
 * own transaction ({@link BookingExpiry}). Stateless: it only reads the bookings' status and end, so a run after a
 * restart, a repeated run or two runs at once end every booking exactly once.
 * <p>
 * At most {@link #BATCH} bookings per status and run; the next run continues. A booking that fails is logged and
 * skipped, so it cannot block the others.
 */
@Service
class BookingExpiryJob {

	static final int BATCH = 500;

	private static final Logger log = LoggerFactory.getLogger(BookingExpiryJob.class);

	private final BookingRepository bookings;
	private final BookingExpiry expiry;
	private final Clock clock;

	BookingExpiryJob(BookingRepository bookings, BookingExpiry expiry, Clock clock) {
		this.bookings = bookings;
		this.expiry = expiry;
		this.clock = clock;
	}

	/** @return how many bookings were ended */
	public int run() {
		Instant now = clock.instant();
		int ended = expire(bookings.findIdsByStatusAndEndTimeBefore(BookingStatus.BOOKED, now, Limit.of(BATCH)), now)
				+ expire(bookings.findIdsByStatusAndEndTimeBefore(BookingStatus.CHECKED_IN,
						now.minus(BookingExpiry.MISSING_CHECKOUT_AFTER), Limit.of(BATCH)), now);
		if (ended > 0) {
			log.info("Booking expiry: {} bookings ended", ended);
		}
		return ended;
	}

	private int expire(List<Long> ids, Instant now) {
		int ended = 0;
		for (long id : ids) {
			try {
				if (expiry.expire(id, now)) {
					ended++;
				}
			}
			catch (RuntimeException e) {
				log.error("Booking expiry failed for booking {}", id, e);
			}
		}
		return ended;
	}

}
