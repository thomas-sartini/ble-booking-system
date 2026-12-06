package ch.hslu.blebooking.backend.user;

import java.time.Instant;

/**
 * A user as the admin list shows it. Never contains the password hash.
 */
public record AdminUserDto(Long id, String email, String username, String firstName, String lastName, Role role,
		AccountStatus status, Instant createdAt) {
}
