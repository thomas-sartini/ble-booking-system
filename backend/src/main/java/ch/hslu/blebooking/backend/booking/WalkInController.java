package ch.hslu.blebooking.backend.booking;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Walk-in on a resource (FR-03.05). Lives in the booking module because it creates a booking. Requires
 * authentication.
 */
@RestController
class WalkInController {

	private final WalkIn walkIn;

	WalkInController(WalkIn walkIn) {
		this.walkIn = walkIn;
	}

	@GetMapping("/resources/{id}/walk-in")
	WalkInOptions options(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return walkIn.options(id, Long.parseLong(jwt.getSubject()), jwt.getClaimAsString("role"));
	}

	@PostMapping("/resources/{id}/walk-in")
	ResponseEntity<BookingDto> create(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody(required = false) WalkInRequest request) {
		BookingDto booking = walkIn.create(id, request, Long.parseLong(jwt.getSubject()),
				jwt.getClaimAsString("role"));
		return ResponseEntity.created(URI.create("/bookings/" + booking.id())).body(booking);
	}

}
