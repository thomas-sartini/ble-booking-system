package ch.hslu.blebooking.backend.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.auth.dto.AcceptInvitationRequest;
import ch.hslu.blebooking.backend.auth.dto.InvitationInfoDto;
import ch.hslu.blebooking.backend.auth.internal.InvitationService;
import ch.hslu.blebooking.backend.user.UserDto;
import jakarta.validation.Valid;

/**
 * Public endpoints behind the link in the invitation mail. No login: the token is the credential (permitted by
 * SecurityConfig). Any invalid token is {@code 410 INVITATION_INVALID}.
 */
@RestController
@RequestMapping("/invitations")
class InvitationController {

	private final InvitationService invitations;

	InvitationController(InvitationService invitations) {
		this.invitations = invitations;
	}

	@GetMapping("/{token}")
	InvitationInfoDto describe(@PathVariable String token) {
		return invitations.describe(token);
	}

	@PostMapping("/{token}/accept")
	@ResponseStatus(HttpStatus.CREATED)
	UserDto accept(@PathVariable String token, @RequestBody @Valid AcceptInvitationRequest request) {
		return invitations.accept(token, request);
	}

}
