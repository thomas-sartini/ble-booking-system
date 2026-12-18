package ch.hslu.blebooking.backend.booking.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.common.config.BookingProperties;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.WeeklyWindow;

/**
 * Booking rules shared by the availability grid and booking creation (docs/api/booking-api.md, D6-D10),
 * so both always agree on zone, slot grid, past, horizon and overlap.
 */
@Component
class BookingRules {

	/**
	 * A booking can be changed (extended or cancelled) until the check-in window opens, 10 min before the start
	 * (docs/api/ble-protocol.md D-S3). From then on a ticket may already exist for the booked interval.
	 */
	static final Duration CHANGE_CUTOFF = Duration.ofMinutes(10);

	/** D10: only these statuses block a slot. */
	static final List<BookingStatus> BLOCKING = List.of(BookingStatus.BOOKED, BookingStatus.CHECKED_IN);

	private final BookingProperties properties;

	BookingRules(BookingProperties properties) {
		this.properties = properties;
	}

	ZoneId zone() {
		return properties.zone();
	}

	int slotMinutes() {
		return properties.slotMinutes();
	}

	Duration slot() {
		return Duration.ofMinutes(properties.slotMinutes());
	}

	Duration maxDuration() {
		return properties.maxDuration();
	}

	Duration horizon() {
		return properties.horizon();
	}

	/** D6: slot starts of a window, window start + n x slot, as long as the slot ends inside the window. */
	List<LocalTime> slotStarts(WeeklyWindow window) {
		Duration slot = slot();
		List<LocalTime> starts = new ArrayList<>();
		// the second condition stops at midnight instead of wrapping around to the next day
		for (LocalTime t = window.start(); !t.plus(slot).isAfter(window.end()) && t.plus(slot).isAfter(t);
				t = t.plus(slot)) {
			starts.add(t);
		}
		return starts;
	}

	/** D6: the local time lies on the slot grid of the window (window start + n x slot). */
	boolean onGrid(WeeklyWindow window, LocalTime time) {
		if (time.isBefore(window.start())) {
			return false;
		}
		Duration offset = Duration.between(window.start(), time);
		return offset.toNanos() % slot().toNanos() == 0;
	}

	/** A slot or booking that starts now or earlier is in the past. */
	boolean isPast(Instant start, Instant now) {
		return !start.isAfter(now);
	}

	/** D8: the start lies more than the horizon ahead. */
	boolean beyondHorizon(Instant start, Instant now) {
		return start.isAfter(now.plus(properties.horizon()));
	}

	/**
	 * D12 (#222, #225): a booking can be extended or cancelled while it is BOOKED and {@code now < start − 10 min}.
	 * Also drives the {@code cancellable} flag of the API.
	 */
	boolean isChangeable(Booking booking, Instant now) {
		return booking.getStatus() == BookingStatus.BOOKED
				&& now.isBefore(booking.getStartTime().minus(CHANGE_CUTOFF));
	}

	/**
	 * Throws unless {@link #isChangeable}: {@code INVALID_STATUS} if the booking is not BOOKED,
	 * {@code CHANGE_WINDOW_CLOSED} if it is BOOKED but the check-in window has opened.
	 */
	void requireChangeable(Booking booking, Instant now) {
		requireChangeable(booking.getStatus(), booking.getStartTime(), now);
	}

	/** Same as {@link #requireChangeable(Booking, Instant)} for a booking given by its status and start. */
	void requireChangeable(BookingStatus status, Instant start, Instant now) {
		if (status != BookingStatus.BOOKED) {
			throw new ApiException(ErrorCode.INVALID_STATUS,
					"This booking is " + status + " and can no longer be changed.");
		}
		if (!now.isBefore(start.minus(CHANGE_CUTOFF))) {
			throw new ApiException(ErrorCode.CHANGE_WINDOW_CLOSED,
					"A booking can only be changed until " + CHANGE_CUTOFF.toMinutes() + " minutes before its start.");
		}
	}

	/** Half-open intervals: adjacent intervals (end = next start) do not overlap. */
	static boolean overlaps(Instant aStart, Instant aEnd, Instant bStart, Instant bEnd) {
		return aStart.isBefore(bEnd) && aEnd.isAfter(bStart);
	}

}
