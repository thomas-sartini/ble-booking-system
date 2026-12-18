package ch.hslu.blebooking.backend.booking.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;

/**
 * Inserts new bookings for POST /bookings and the walk-in, and flushes extended bookings (#222). Overlaps are prevented by the exclusion constraint
 * {@code booking_active_overlap_excl} (V4), not by a prior SELECT, so concurrent requests cannot both succeed. The
 * losing request gets {@code BOOKING_OVERLAP}, whether PostgreSQL reports the exclusion violation (23P01) or a
 * deadlock between the two inserts (40P01). Runs in the caller's transaction.
 */
@Service
class BookingWriter {

	/** SQLState of an exclusion constraint violation in PostgreSQL. */
	private static final String EXCLUSION_VIOLATION = "23P01";
	/**
	 * SQLState of a deadlock in PostgreSQL. Two concurrent inserts for overlapping slots can wait for each other while
	 * checking the exclusion constraint; PostgreSQL then aborts one of them with 40P01 instead of 23P01 (the same holds
	 * for an extension racing an insert or another extension). The write is the only statement here that can
	 * deadlock, so it means the same as an overlap.
	 */
	private static final String DEADLOCK_DETECTED = "40P01";
	private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

	private final BookingRepository bookingRepository;

	BookingWriter(BookingRepository bookingRepository) {
		this.bookingRepository = bookingRepository;
	}

	/** Saves and flushes, so an overlap is reported here as {@code BOOKING_OVERLAP}. */
	Booking insert(Booking booking) {
		return overlapSafe(booking);
	}

	/**
	 * Flushes a changed (extended) booking. The exclusion constraint is not deferrable, so PostgreSQL checks it for
	 * the UPDATE as well; an overlap with another blocking booking is reported here as {@code BOOKING_OVERLAP}.
	 */
	Booking update(Booking booking) {
		return overlapSafe(booking);
	}

	private Booking overlapSafe(Booking booking) {
		try {
			return bookingRepository.saveAndFlush(booking);
		}
		catch (DataIntegrityViolationException e) {
			if (hasSqlState(e, EXCLUSION_VIOLATION)) {
				throw overlap();
			}
			throw e;
		}
		catch (CannotAcquireLockException e) {
			if (hasSqlState(e, DEADLOCK_DETECTED)) {
				throw overlap();
			}
			throw e;
		}
	}

	/** D11: price per hour x duration in hours, HALF_UP to 2 decimals. */
	/** Audit entry BOOKING_CREATED (bookingId, resourceId, start, end, price, walkIn) for a booking just inserted (FR-07.03). */
	static AuditEntry created(Booking booking, long userId, boolean walkIn) {
		return new AuditEntry(userId, "BOOKING_CREATED", "BOOKING", booking.getId(), AuditOutcome.SUCCESS,
				Map.of("bookingId", booking.getId(), "resourceId", booking.getResourceId(), "start",
						booking.getStartTime().toString(), "end", booking.getEndTime().toString(), "price",
						BookingMapper.price(booking), "walkIn", walkIn));
	}

	static BigDecimal price(String pricePerHour, Duration duration) {
		return new BigDecimal(pricePerHour)
			.multiply(BigDecimal.valueOf(duration.toMinutes()))
			.divide(MINUTES_PER_HOUR, 2, RoundingMode.HALF_UP);
	}

	private static ApiException overlap() {
		return new ApiException(ErrorCode.BOOKING_OVERLAP, "The resource is already booked at this time.");
	}

	private static boolean hasSqlState(Throwable e, String sqlState) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && sqlState.equals(sql.getSQLState())) {
				return true;
			}
		}
		return false;
	}

}
