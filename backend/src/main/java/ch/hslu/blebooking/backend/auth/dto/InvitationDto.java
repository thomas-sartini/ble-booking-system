package ch.hslu.blebooking.backend.auth.dto;

import java.time.Instant;

import ch.hslu.blebooking.backend.user.Role;

/**
 * An open invitation. Never contains the token: it is only sent by mail.
 */
public record InvitationDto(Long id, String email, Role role, Instant createdAt, Instant expiresAt) {
}
