package ch.hslu.blebooking.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AcceptInvitationRequest(
	@NotBlank @Size(min = 3, max = 50) @Pattern(regexp = "[A-Za-z0-9._-]+",
			message = "may only contain letters, digits, '.', '_' and '-'") String username,
	@NotBlank @Size(max = 50) String firstName,
	@NotBlank @Size(max = 50) String lastName,
	@NotBlank @Size(min = 10, max = 128) String password
) {

	@Override
	public String toString() {
		return "AcceptInvitationRequest[username=" + username + "]";
	}

}
