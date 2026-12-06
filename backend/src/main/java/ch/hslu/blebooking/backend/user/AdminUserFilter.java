package ch.hslu.blebooking.backend.user;

/**
 * Filter of the admin user list; every field is optional.
 *
 * @param role   only this role
 * @param status only this status
 * @param query  text that must appear in the email, username, first name or last name (case-insensitive)
 */
public record AdminUserFilter(Role role, AccountStatus status, String query) {
}
