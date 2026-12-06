package ch.hslu.blebooking.backend.audit;

import java.time.Instant;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;

/**
 * Audit log view (FR-07.04). ADMIN only; other roles get {@code 403}. Read-only: there are no endpoints to change or
 * delete entries. The methods are public so that the method security proxy always applies.
 */
@RestController
@RequestMapping("/admin/audit-log")
@PreAuthorize("hasRole('ADMIN')")
class AuditLogAdminController {

	private final AuditLogQuery auditLog;

	AuditLogAdminController(AuditLogQuery auditLog) {
		this.auditLog = auditLog;
	}

	/** {@code from}/{@code to} are ISO-8601 instants with offset, e.g. {@code 2026-12-01T00:00:00+01:00}. */
	@GetMapping
	public PageResult<AuditLogEntryDto> list(@RequestParam(required = false) String action,
			@RequestParam(required = false) AuditOutcome outcome,
			@RequestParam(required = false) Long actorId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "" + Paging.DEFAULT_SIZE) int size) {
		String trimmed = action == null || action.isBlank() ? null : action.strip();
		return auditLog.search(new AuditLogFilter(trimmed, outcome, actorId, from, to), page, size);
	}

}
