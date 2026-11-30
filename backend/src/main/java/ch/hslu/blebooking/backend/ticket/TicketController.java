package ch.hslu.blebooking.backend.ticket;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /bookings/{id}/tickets (docs/api/ble-protocol.md §12.2). Requires authentication; only the booking's owner gets
 * a ticket.
 */
@RestController
class TicketController {

	private final TicketIssuing tickets;

	TicketController(TicketIssuing tickets) {
		this.tickets = tickets;
	}

	@PostMapping("/bookings/{id}/tickets")
	TicketResponse issue(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody IssueTicketRequest request) {
		return tickets.issue(id, Long.parseLong(jwt.getSubject()), request);
	}

}
