package ch.hslu.blebooking.backend.user;

/**
 * Published when an admin deactivates an account. Delivered synchronously in the transaction of the change, so a
 * listener (the auth module revokes the refresh tokens) is committed or rolled back together with it.
 */
public record UserDeactivated(long userId) {
}
