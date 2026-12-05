package ch.hslu.blebooking.backend.booking;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * What a walk-in on a resource would look like right now (FR-03.05), in the booking zone.
 *
 * @param start     the start a walk-in would get: now, rounded down to the minute
 * @param freeUntil the end of the free time: the next blocking booking or the end of the window, whichever comes
 *                  first; {@code null} if the resource is not free now (booked, or outside the user's windows)
 * @param durations the durations in minutes that end by {@code freeUntil}, ascending; empty if none fits
 */
public record WalkInOptions(OffsetDateTime start, OffsetDateTime freeUntil, List<Integer> durations) {
}
