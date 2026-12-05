package ch.hslu.blebooking.backend.booking;

import java.time.Instant;

/**
 * Filter of the admin booking list (FR-04.05). Every field is optional; {@code null} means "any". {@code from} and
 * {@code to} select the bookings that overlap [from, to): a booking that runs across a bound is included.
 */
public record AdminBookingFilter(BookingStatus status, Long resourceId, Instant from, Instant to) {
}
