package ch.hslu.blebooking.backend.booking;

import java.time.Instant;

/**
 * Published when a booking reaches a final state that billing needs (docs/api/ble-protocol.md §13.4): COMPLETED from
 * a receipt, and later COMPLETED / NO_SHOW from the scheduled jobs (§13.3). Published once per booking, in the
 * transaction of the transition. Pricing is not part of this event (D-S10).
 *
 * @param bookingId   booking
 * @param status      COMPLETED or NO_SHOW
 * @param actualStart terminal time of the check-in, {@code null} for NO_SHOW
 * @param actualEnd   terminal time of the end receipt, or the booked end for MISSING_CHECKOUT; {@code null} for NO_SHOW
 * @param endReason   why the booking ended, {@code null} for NO_SHOW
 */
public record BookingFinished(long bookingId, BookingStatus status, Instant actualStart, Instant actualEnd,
		BookingEndReason endReason) {
}
