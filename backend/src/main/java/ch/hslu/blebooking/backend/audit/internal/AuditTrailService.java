package ch.hslu.blebooking.backend.audit.internal;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditTrail;

@Service
class AuditTrailService implements AuditTrail {

	private final AuditLogRepository logs;
	private final JsonMapper json;
	private final Clock clock;

	AuditTrailService(AuditLogRepository logs, JsonMapper json, Clock clock) {
		this.logs = logs;
		this.json = json;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void record(AuditEntry entry) {
		logs.save(new AuditLog(entry.actorUserId(), entry.action(), entry.targetEntity(),
				clock.instant().truncatedTo(ChronoUnit.MICROS), json.writeValueAsString(entry.details()),
				entry.targetId(), entry.outcome().name()));
	}

}
