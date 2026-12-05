package ch.hslu.blebooking.backend.booking;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receipt conflict endpoints (docs/api/ble-protocol.md §12.4). ADMIN only; other roles get {@code 403}. The methods
 * are public so that the method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/receipt-conflicts")
@PreAuthorize("hasRole('ADMIN')")
class ReceiptConflictAdminController {

	private final ReceiptConflictAdministration conflicts;

	ReceiptConflictAdminController(ReceiptConflictAdministration conflicts) {
		this.conflicts = conflicts;
	}

	@GetMapping
	public List<ReceiptConflictDto> list(@RequestParam(required = false) String status) {
		return conflicts.list(status);
	}

	@PostMapping("/{id}/resolve")
	public ReceiptConflictDto resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
			@RequestBody ResolveReceiptConflictRequest request) {
		return conflicts.resolve(Long.parseLong(jwt.getSubject()), id, request);
	}

}
