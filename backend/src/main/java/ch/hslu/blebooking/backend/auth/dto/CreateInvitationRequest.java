package ch.hslu.blebooking.backend.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import ch.hslu.blebooking.backend.user.Role;

public record CreateInvitationRequest(
	@NotBlank @Email @Size(max = 255) String email,
	@NotNull Role role
) {
}
