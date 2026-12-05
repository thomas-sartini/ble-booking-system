package ch.hslu.blebooking.backend.booking;

import java.time.OffsetDateTime;

/**
 * A booking of any user in the admin view (FR-04.05): the fields of {@link BookingDto} plus its owner, without
 * {@code cancellable}, which only makes sense for the owner. Times are in the booking zone.
 */
public record AdminBookingDto(long id, BookingOwner owner, BookingResource resource, OffsetDateTime start,
		OffsetDateTime end, BookingStatus status, String price, String currency, OffsetDateTime createdAt,
		OffsetDateTime actualStart, OffsetDateTime actualEnd, BookingEndReason endReason) {
}
