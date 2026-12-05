package ch.hslu.blebooking.backend.audit;

import java.time.Instant;

/**
 * Filter of the audit log view (FR-07.04). Every field is optional; {@code null} means "any".
 *
 * @param action  exact action, e.g. {@code TERMINAL_REGISTERED}
 * @param outcome outcome
 * @param actorId id of the user who triggered the action
 * @param from    entries at or after this instant
 * @param to      entries before this instant
 */
public record AuditLogFilter(String action, AuditOutcome outcome, Long actorId, Instant from, Instant to) {
}
