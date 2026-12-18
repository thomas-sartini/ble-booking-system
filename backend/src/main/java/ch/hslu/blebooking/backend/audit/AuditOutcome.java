package ch.hslu.blebooking.backend.audit;

/**
 * Outcome of an audited action (audit_log.outcome, docs/architecture/security.md).
 */
public enum AuditOutcome {

	SUCCESS,
	FAILURE,
	/** Possible attack or tampering, e.g. a receipt with an invalid signature. */
	SECURITY,
	/** Needs a look by an admin, e.g. a receipt conflict. */
	WARNING

}
