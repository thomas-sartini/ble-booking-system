package ch.hslu.blebooking.backend.booking;

/**
 * Published after a booking got a later end (#222). Listeners load what they need by id.
 */
public record BookingExtended(long bookingId) {
}
