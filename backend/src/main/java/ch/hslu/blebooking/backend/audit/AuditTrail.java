package ch.hslu.blebooking.backend.audit;

/**
 * Writes security-relevant events to the audit log (docs/architecture/security.md). Joins the caller's transaction
 * if there is one.
 */
public interface AuditTrail {

	void record(AuditEntry entry);

}
