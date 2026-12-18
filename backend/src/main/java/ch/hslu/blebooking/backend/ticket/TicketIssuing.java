package ch.hslu.blebooking.backend.ticket;

/**
 * Issues check-in tickets (docs/specs/api/rest-api.md). Errors are thrown as
 * {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 */
public interface TicketIssuing {

	/**
	 * Issues a new ticket (new {@code jti} every call, nothing is stored) and a fresh terminal update.
	 * Checks in this order, first failure wins:
	 * <ol>
	 * <li>account ACTIVE, else {@code 403 FORBIDDEN};</li>
	 * <li>{@code deviceId} present, else {@code 400 VALIDATION_ERROR};</li>
	 * <li>booking exists and belongs to the caller (also for admins), else {@code 404 NOT_FOUND};</li>
	 * <li>device exists, belongs to the caller, not revoked, else {@code 409 DEVICE_REVOKED};</li>
	 * <li>booking status BOOKED, else {@code 409 BOOKING_NOT_ACTIVE};</li>
	 * <li>{@code start − 10 min ≤ now ≤ end − 10 min}, else {@code 409 OUTSIDE_CHECKIN_WINDOW};</li>
	 * <li>the resource has an ACTIVE terminal, else {@code 409 NO_TERMINAL}.</li>
	 * </ol>
	 */
	TicketResponse issue(long bookingId, long userId, IssueTicketRequest request);

}
