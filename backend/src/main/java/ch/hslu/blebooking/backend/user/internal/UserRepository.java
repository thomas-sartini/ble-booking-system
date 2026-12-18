package ch.hslu.blebooking.backend.user.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

import ch.hslu.blebooking.backend.user.Role;
import ch.hslu.blebooking.backend.user.UserStatus;

public interface UserRepository extends JpaRepository<User, Long>, JpaSpecificationExecutor<User> {

	/**
	 * Find user by email or username (case-insensitive).
	 * Spring Data JPA generates the query automatically.
	 */
	Optional<User> findByEmailIgnoreCaseOrUsernameIgnoreCase(String email, String username);

	Optional<User> findByEmailIgnoreCase(String email);

	boolean existsByEmailIgnoreCase(String email);

	boolean existsByUsernameIgnoreCase(String username);

	/**
	 * Counts a failed login in one UPDATE, so parallel attempts cannot overwrite each other's count (a read, increment
	 * and write in Java would let an attacker run many guesses in parallel before the lock is set). Locks the account
	 * until {@code lockUntil} once the count reaches {@code maxAttempts}.
	 */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("""
			UPDATE User u SET u.failedAttempts = COALESCE(u.failedAttempts, 0) + 1,
				u.lockedUntil = CASE WHEN COALESCE(u.failedAttempts, 0) + 1 >= :maxAttempts THEN :lockUntil
					ELSE u.lockedUntil END
			WHERE u.id = :id""")
	int recordFailedAttempt(Long id, long maxAttempts, Instant lockUntil);

	/** Locks the rows of the given role and status, ordered by id so that concurrent callers cannot deadlock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM User u WHERE u.role = :role AND u.status = :status ORDER BY u.id")
	List<User> lockByRoleAndStatus(Role role, UserStatus status);

}
