package ch.hslu.blebooking.backend.auth.internal;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface OneTimeTokenRepository extends JpaRepository<OneTimeToken, Long> {

	/** Locks the row, so one token cannot be used twice by concurrent requests. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT t FROM OneTimeToken t WHERE t.tokenHash = :tokenHash AND t.purpose = :purpose")
	Optional<OneTimeToken> findByTokenHashAndPurposeForUpdate(String tokenHash, String purpose);

	/** Marks the unused tokens of a user as used, so only the newest mail works. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE OneTimeToken t SET t.usedAt = :at WHERE t.userId = :userId AND t.purpose = :purpose AND t.usedAt IS NULL")
	int invalidateOpen(Long userId, String purpose, Instant at);

}
