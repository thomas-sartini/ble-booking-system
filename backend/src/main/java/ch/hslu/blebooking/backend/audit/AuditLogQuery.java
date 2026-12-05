package ch.hslu.blebooking.backend.audit;

import ch.hslu.blebooking.backend.common.paging.PageResult;

/**
 * Read-only access to the audit log (FR-07.04). Only for admins; the controller enforces the role. There is
 * deliberately no way to change or delete entries.
 */
public interface AuditLogQuery {

	/**
	 * Matching entries, newest first. {@code VALIDATION_ERROR} for an invalid page or size (see
	 * {@link ch.hslu.blebooking.backend.common.paging.Paging}) or {@code from} after {@code to}.
	 */
	PageResult<AuditLogEntryDto> search(AuditLogFilter filter, int page, int size);

}
