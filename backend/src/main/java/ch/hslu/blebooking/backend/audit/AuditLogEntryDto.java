package ch.hslu.blebooking.backend.audit;

import java.time.Instant;
import java.util.Map;

/**
 * An audit log entry as shown to admins (FR-07.04).
 *
 * @param actorId       user who triggered the action, {@code null} for the system or a deleted user
 * @param actorUsername username of the actor, {@code null} if there is none
 * @param targetId      id of the target, {@code null} if the target has no numeric id
 * @param details       the stored key-value details; never tickets, keys or signatures (§13.5)
 */
public record AuditLogEntryDto(long id, Instant timestamp, Long actorId, String actorUsername, String action,
		String targetEntity, Long targetId, AuditOutcome outcome, Map<String, Object> details) {
}
