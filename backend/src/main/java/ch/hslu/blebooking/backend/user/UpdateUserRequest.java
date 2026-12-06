package ch.hslu.blebooking.backend.user;

/**
 * Change of a user by an admin. Fields that are {@code null} stay as they are.
 *
 * @param status {@code ACTIVE} or {@code DEACTIVATED}
 */
public record UpdateUserRequest(String firstName, String lastName, Role role, AccountStatus status) {
}
