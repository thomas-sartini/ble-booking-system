package ch.hslu.blebooking.backend.booking.internal;

import java.time.Instant;

import ch.hslu.blebooking.backend.booking.BookingStatus;

/** Unlocked snapshot of a booking, see {@link BookingRepository#findRef}. */
record BookingRef(Long resourceId, Instant startTime, Instant endTime, BookingStatus status) {
}
