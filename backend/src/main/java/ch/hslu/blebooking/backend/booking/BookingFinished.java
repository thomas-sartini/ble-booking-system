package ch.hslu.blebooking.backend.booking;

import java.time.Instant;

/**
 * Published when a booking reaches a final state that billing needs (docs/specs/api/billing.md): COMPLETED from
 * a receipt, COMPLETED (MISSING_CHECKOUT) or NO_SHOW from the expiry job. Published once per transition, in
 * the transaction of the transition. Normally a booking has one; a NO_SHOW booking whose CHECK_IN arrives late
 * (LATE_SYNC) is checked in again and later gets a second event with COMPLETED, which supersedes the NO_SHOW. Pricing
 * is
 * not part of this event.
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
