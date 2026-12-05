package ch.hslu.blebooking.backend.device.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<Device, Long> {

	Optional<Device> findByKeyId(String keyId);

	Optional<Device> findByIdAndUserId(long id, long userId);

	boolean existsByKeyIdAndUserId(String keyId, long userId);

	/** The user's devices, newest first (GET /devices). */
	List<Device> findByUserIdOrderByCreatedAtDescIdDesc(long userId);

	/** The user's active devices, oldest first. */
	List<Device> findByUserIdAndRevokedAtIsNullOrderByCreatedAtAscIdAsc(long userId);

	/**
	 * Locks the user's active devices until the end of the transaction, so two registrations of the same user run one
	 * after the other and the limit of active devices holds.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT d FROM Device d WHERE d.userId = :userId AND d.revokedAt IS NULL")
	List<Device> lockActiveByUserId(@Param("userId") long userId);

	/**
	 * Inserts a device unless its key ID already exists. Returns 1 if inserted, 0 if the key ID was taken (also by a
	 * concurrent registration, without a constraint violation that would break the transaction).
	 */
	@Modifying(flushAutomatically = true)
	@Query(value = """
			INSERT INTO device (user_id, name, public_key, key_id, created_at)
			VALUES (:userId, :name, :publicKey, :keyId, :createdAt)
			ON CONFLICT (key_id) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(@Param("userId") long userId, @Param("name") String name,
			@Param("publicKey") String publicKey, @Param("keyId") String keyId, @Param("createdAt") Instant createdAt);

}
