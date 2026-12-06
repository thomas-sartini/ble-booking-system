package ch.hslu.blebooking.backend.resource;

/**
 * Result of a status change.
 *
 * @param cancelledBookings number of future BOOKED bookings that were cancelled; 0 for ACTIVE and for no change
 */
public record ResourceStatusResult(long id, ResourceStatus status, int cancelledBookings) {
}
