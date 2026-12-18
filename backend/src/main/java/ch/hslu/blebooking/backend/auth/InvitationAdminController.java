package ch.hslu.blebooking.backend.auth;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.auth.dto.BulkInvitationRequest;
import ch.hslu.blebooking.backend.auth.dto.BulkInvitationResponse;
import ch.hslu.blebooking.backend.auth.dto.CreateInvitationRequest;
import ch.hslu.blebooking.backend.auth.dto.InvitationDto;
import ch.hslu.blebooking.backend.auth.internal.BulkInvitationService;
import ch.hslu.blebooking.backend.auth.internal.InvitationService;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import jakarta.validation.Valid;

/**
 * Invitation administration (FR-01.01). ADMIN only; other roles get {@code 403}. The methods are public so that the
 * method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/invitations")
@PreAuthorize("hasRole('ADMIN')")
class InvitationAdminController {

	private final InvitationService invitations;
	private final BulkInvitationService bulkInvitations;

	InvitationAdminController(InvitationService invitations, BulkInvitationService bulkInvitations) {
		this.invitations = invitations;
		this.bulkInvitations = bulkInvitations;
	}

	@PostMapping
	public ResponseEntity<InvitationDto> create(@AuthenticationPrincipal Jwt jwt,
			@RequestBody @Valid CreateInvitationRequest request) {
		InvitationDto created = invitations.create(Long.parseLong(jwt.getSubject()), request.email(),
				request.role());
		return ResponseEntity.created(URI.create("/admin/invitations/" + created.id())).body(created);
	}

	/**
	 * Up to {@value BulkInvitationRequest#MAX_ROWS} invitations at once. {@code 200} also if some rows failed: the
	 * body tells for each row what happened.
	 */
	@PostMapping("/bulk")
	public BulkInvitationResponse createBulk(@AuthenticationPrincipal Jwt jwt,
			@RequestBody @Valid BulkInvitationRequest request) {
		return bulkInvitations.create(Long.parseLong(jwt.getSubject()), request.invitations());
	}

	/** Open invitations only: not used, not revoked, not expired. Newest first. */
	@GetMapping
	public PageResult<InvitationDto> list(@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		return invitations.listOpen(page, size);
	}

	@DeleteMapping("/{id}")
	public ResponseEntity<Void> revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		invitations.revoke(Long.parseLong(jwt.getSubject()), id);
		return ResponseEntity.noContent().build();
	}

}
