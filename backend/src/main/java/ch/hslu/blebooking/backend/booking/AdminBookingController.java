package ch.hslu.blebooking.backend.booking;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;

/**
 * All bookings for admins (FR-04.05) and cancelling any of them (#225). ADMIN only; other roles get {@code 403}. The methods are public so that the
 * method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/bookings")
@PreAuthorize("hasRole('ADMIN')")
class AdminBookingController {

	private final BookingAdministration bookings;

	AdminBookingController(BookingAdministration bookings) {
		this.bookings = bookings;
	}

	/** {@code from}/{@code to} are ISO-8601 instants with offset, e.g. {@code 2026-12-01T00:00:00+01:00}. */
	@GetMapping
	public PageResult<AdminBookingDto> list(@RequestParam(required = false) BookingStatus status,
			@RequestParam(required = false) Long resourceId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		return bookings.search(new AdminBookingFilter(status, resourceId, from, to), page, size);
	}

	/** #225: 204 also if the booking was already CANCELLED. */
	@PostMapping("/{id}/cancel")
	public ResponseEntity<Void> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		bookings.cancel(id, Long.parseLong(jwt.getSubject()));
		return ResponseEntity.noContent().build();
	}

}
