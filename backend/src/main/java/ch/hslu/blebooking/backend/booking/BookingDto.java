package ch.hslu.blebooking.backend.booking;

import java.time.OffsetDateTime;

/**
 * A booking as returned by the API, the "Booking" shape of the contract. Times are in the booking zone,
 * the price is a string with 2 decimals.
 * <p>
 * The last three fields come from the terminal receipts and the expiry job (docs/specs/ble/recovery-and-sync.md) and
 * are {@code null} until set:
 *
 * @param actualStart terminal time of the check-in
 * @param actualEnd   terminal time of the check-out or AUTO_END, or the booked end for MISSING_CHECKOUT
 * @param endReason   CHECK_OUT, AUTO_END or MISSING_CHECKOUT; set together with {@code actualEnd}
 */
public record BookingDto(long id, BookingResource resource, OffsetDateTime start, OffsetDateTime end,
		BookingStatus status, String price, String currency, boolean cancellable, OffsetDateTime createdAt,
		OffsetDateTime actualStart, OffsetDateTime actualEnd, BookingEndReason endReason) {
}
