package ch.hslu.blebooking.backend.booking;

/**
 * Body of POST /resources/{id}/walk-in (FR-03.05). Completeness is checked by the service, because the account check
 * comes first in the validation order.
 *
 * @param durationMinutes one of {@link WalkIn#DURATIONS}
 */
public record WalkInRequest(Integer durationMinutes) {
}
