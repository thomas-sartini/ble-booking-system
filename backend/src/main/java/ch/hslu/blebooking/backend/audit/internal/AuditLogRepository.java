package ch.hslu.blebooking.backend.audit.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long>, JpaSpecificationExecutor<AuditLog> {

	/** Username of an actor, for the audit log view. */
	interface ActorName {

		Long getId();

		String getUsername();

	}

	/**
	 * Usernames of the given actors. Read from the user table directly, like {@link #insert}, because the audit
	 * module must not depend on the user module (it records events of every module).
	 */
	@Query(value = "SELECT id AS id, username AS username FROM \"user\" WHERE id IN (:ids)", nativeQuery = true)
	List<ActorName> findActorNames(@Param("ids") Collection<Long> ids);

	/**
	 * Inserts an entry. The actor is looked up in the same statement: an actor that is not (or no longer) a user is
	 * stored as {@code NULL}, as {@code ON DELETE SET NULL} does for a user deleted later. So a request with the token
	 * of a deleted user is still audited instead of failing on the foreign key.
	 */
	@Modifying
	@Query(value = """
			INSERT INTO audit_log (actor_user_id, action, target_entity, "timestamp", details, target_id, outcome)
			VALUES ((SELECT id FROM "user" WHERE id = :actorUserId), :action, :targetEntity, :timestamp,
			        CAST(:details AS jsonb), :targetId, :outcome)
			""", nativeQuery = true)
	void insert(@Param("actorUserId") Long actorUserId, @Param("action") String action,
			@Param("targetEntity") String targetEntity, @Param("timestamp") Instant timestamp,
			@Param("details") String details, @Param("targetId") Long targetId, @Param("outcome") String outcome);

}
