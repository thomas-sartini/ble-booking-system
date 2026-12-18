package ch.hslu.blebooking.backend.ticket;

/**
 * Body of POST /bookings/{id}/tickets (docs/specs/api/rest-api.md): the caller's registered device the ticket is
 * bound to. Checked by the service.
 */
public record IssueTicketRequest(Long deviceId) {
}
