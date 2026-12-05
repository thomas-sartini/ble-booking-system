package ch.hslu.blebooking.backend.resource;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Terminal administration endpoints (docs/api/ble-protocol.md §12.4). ADMIN only; other roles get {@code 403}.
 * The methods are public so that the method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/terminals")
@PreAuthorize("hasRole('ADMIN')")
class TerminalAdminController {

	private final TerminalAdministration terminals;

	TerminalAdminController(TerminalAdministration terminals) {
		this.terminals = terminals;
	}

	/** Returns the provisioning bundle (§15.1); it is shown once, the backend does not keep it. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProvisioningBundle register(@AuthenticationPrincipal Jwt jwt,
			@RequestBody RegisterTerminalRequest request) {
		return terminals.register(Long.parseLong(jwt.getSubject()), request);
	}

	@GetMapping
	public List<TerminalDto> list() {
		return terminals.list();
	}

	@PatchMapping("/{id}")
	public TerminalDto updateStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody UpdateTerminalStatusRequest request) {
		return terminals.updateStatus(Long.parseLong(jwt.getSubject()), id, request);
	}

}
