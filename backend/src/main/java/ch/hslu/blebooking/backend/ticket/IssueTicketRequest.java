package ch.hslu.blebooking.backend.ticket;

/**
 * Body of POST /bookings/{id}/tickets (docs/api/ble-protocol.md §12.2): the caller's registered device the ticket is
 * bound to. Checked by the service.
 */
public record IssueTicketRequest(Long deviceId) {
}
