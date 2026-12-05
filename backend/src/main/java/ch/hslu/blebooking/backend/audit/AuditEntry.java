package ch.hslu.blebooking.backend.audit;

import java.util.Map;
import java.util.Objects;

/**
 * One audit log entry. {@code details} must never contain tickets, keys or signatures (docs/api/ble-protocol.md
 * §13.5).
 *
 * @param actorUserId  user who triggered the action, or {@code null}
 * @param action       e.g. {@code RECEIPT_REJECTED} (max 50 chars)
 * @param targetEntity e.g. {@code TERMINAL} (max 20 chars)
 * @param targetId     id of the target, or {@code null}
 * @param outcome      outcome
 * @param details      small key-value map, stored as JSON; may be empty
 */
public record AuditEntry(Long actorUserId, String action, String targetEntity, Long targetId, AuditOutcome outcome,
		Map<String, Object> details) {

	public AuditEntry {
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(targetEntity, "targetEntity");
		Objects.requireNonNull(outcome, "outcome");
		details = details == null ? Map.of() : details;
	}

}
