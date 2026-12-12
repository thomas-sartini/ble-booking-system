package ch.hslu.blebooking.backend.booking;

import java.time.OffsetDateTime;

/**
 * Body of PATCH /bookings/{id} (#222): the new, later end. Any offset or Z. Start and id stay the same.
 * Completeness is checked by the service, like {@link CreateBookingRequest}.
 */
public record ExtendBookingRequest(OffsetDateTime end) {
}
