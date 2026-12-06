package ch.hslu.blebooking.backend.auth.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface InvitationRepository extends JpaRepository<Invitation, Long> {

	Optional<Invitation> findByTokenHash(String tokenHash);

	/** Locks the row, so one invitation cannot be accepted twice by concurrent requests. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT i FROM Invitation i WHERE i.tokenHash = :tokenHash")
	Optional<Invitation> findByTokenHashForUpdate(String tokenHash);

	@Query("SELECT i FROM Invitation i WHERE i.usedAt IS NULL AND i.revokedAt IS NULL AND i.expiresAt > :now")
	Page<Invitation> findOpen(Instant now, Pageable pageable);

	@Query("""
			SELECT i FROM Invitation i
			WHERE LOWER(i.email) = LOWER(:email) AND i.usedAt IS NULL AND i.revokedAt IS NULL
			""")
	List<Invitation> findUnusedForEmail(String email);

}
