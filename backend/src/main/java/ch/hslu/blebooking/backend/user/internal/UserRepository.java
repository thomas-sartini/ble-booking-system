package ch.hslu.blebooking.backend.user.internal;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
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

	/** Locks the rows of the given role and status, ordered by id so that concurrent callers cannot deadlock. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT u FROM User u WHERE u.role = :role AND u.status = :status ORDER BY u.id")
	List<User> lockByRoleAndStatus(Role role, UserStatus status);

}
