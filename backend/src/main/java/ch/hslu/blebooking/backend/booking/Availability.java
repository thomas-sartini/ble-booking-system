package ch.hslu.blebooking.backend.booking;

import java.time.LocalDate;
import java.util.List;

/**
 * Slot grid of a resource between two local dates, both inclusive, with one entry per date. It also carries the
 * configured booking limits, so clients show the rules the backend enforces instead of their own copies.
 *
 * @param maxDurationMinutes longest allowed booking ({@code app.booking.max-duration})
 * @param horizonDays        how many days ahead a booking may start ({@code app.booking.horizon})
 */
public record Availability(long resourceId, String timeZone, int slotMinutes, long maxDurationMinutes,
		long horizonDays, LocalDate from, LocalDate to, List<DayAvailability> days) {
}
