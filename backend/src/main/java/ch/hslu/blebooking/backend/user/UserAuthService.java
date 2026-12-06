package ch.hslu.blebooking.backend.user;

import java.util.Optional;

/**
 * Public API for the auth module to perform user lookups and track login attempts
 * without accessing user.internal classes directly.
 */
public interface UserAuthService {

	/**
	 * Find a user by email or username (case-insensitive).
	 * @param identifier email or username
	 * @return user details if found
	 */
	Optional<AuthUserDetails> findByIdentifier(String identifier);

	/**
	 * Find a user by email (case-insensitive). Unlike {@link #findByIdentifier(String)} a username never matches.
	 * @param email the email address
	 * @return user details if found
	 */
	Optional<AuthUserDetails> findByEmail(String email);

	/**
	 * Find a user by ID.
	 * @param userId the user ID
	 * @return user details if found
	 */
	Optional<AuthUserDetails> findById(Long userId);

	/**
	 * Record a failed login attempt. Increments failed_attempts and locks the account
	 * if the threshold is exceeded.
	 * @param userId the user ID
	 */
	void recordFailedAttempt(Long userId);

	/**
	 * Record a successful login. Resets failed_attempts to 0 and clears locked_until.
	 * @param userId the user ID
	 */
	void recordSuccessfulLogin(Long userId);

	/**
	 * Set a new password hash and clear the login throttling (failed attempts and lock).
	 * @param userId the user ID
	 * @param passwordHash hashed password (Argon2)
	 */
	void updatePassword(Long userId, String passwordHash);

}
