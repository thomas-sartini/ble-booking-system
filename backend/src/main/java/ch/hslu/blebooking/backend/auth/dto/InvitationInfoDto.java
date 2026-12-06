package ch.hslu.blebooking.backend.auth.dto;

import ch.hslu.blebooking.backend.user.Role;

/**
 * What the registration page shows for a valid invitation token.
 */
public record InvitationInfoDto(String email, Role role) {
}
