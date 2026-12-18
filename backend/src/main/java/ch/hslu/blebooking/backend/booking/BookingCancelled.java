package ch.hslu.blebooking.backend.booking;

/**
 * Published after a booking was really cancelled, not on an idempotent repeat.
 */
public record BookingCancelled(long bookingId) {
}
