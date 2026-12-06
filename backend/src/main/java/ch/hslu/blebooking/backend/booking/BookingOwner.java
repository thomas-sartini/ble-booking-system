package ch.hslu.blebooking.backend.booking;

/**
 * The owner of a booking in the admin view (FR-04.05). {@code username} and {@code email} are {@code null} only if
 * the user no longer exists, which cannot happen while the booking exists (ON DELETE CASCADE).
 */
public record BookingOwner(long id, String username, String email) {
}
