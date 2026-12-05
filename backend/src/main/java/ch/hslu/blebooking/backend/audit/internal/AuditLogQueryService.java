package ch.hslu.blebooking.backend.audit.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.audit.AuditLogEntryDto;
import ch.hslu.blebooking.backend.audit.AuditLogFilter;
import ch.hslu.blebooking.backend.audit.AuditLogQuery;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;

@Service
class AuditLogQueryService implements AuditLogQuery {

	private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("timestamp"), Sort.Order.desc("id"));
	private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {
	};

	private final AuditLogRepository logs;
	private final JsonMapper json;

	AuditLogQueryService(AuditLogRepository logs, JsonMapper json) {
		this.logs = logs;
		this.json = json;
	}

	@Override
	@Transactional(readOnly = true)
	public PageResult<AuditLogEntryDto> search(AuditLogFilter filter, int page, int size) {
		var request = Paging.request(page, size, NEWEST_FIRST);
		Paging.checkRange(filter.from(), filter.to());
		Page<AuditLog> result = logs.findAll(matching(filter), request);
		return PageResult.of(result, this::toDtos);
	}

	private static Specification<AuditLog> matching(AuditLogFilter f) {
		return (root, query, cb) -> {
			List<Predicate> where = new ArrayList<>();
			if (f.action() != null) {
				where.add(cb.equal(root.get("action"), f.action()));
			}
			if (f.outcome() != null) {
				where.add(cb.equal(root.get("outcome"), f.outcome().name()));
			}
			if (f.actorId() != null) {
				where.add(cb.equal(root.get("actorUserId"), f.actorId()));
			}
			if (f.from() != null) {
				where.add(cb.greaterThanOrEqualTo(root.get("timestamp"), f.from()));
			}
			if (f.to() != null) {
				where.add(cb.lessThan(root.get("timestamp"), f.to()));
			}
			return cb.and(where.toArray(Predicate[]::new));
		};
	}

	private List<AuditLogEntryDto> toDtos(List<AuditLog> entries) {
		List<Long> actorIds = entries.stream().map(AuditLog::getActorUserId).filter(Objects::nonNull).distinct()
			.toList();
		Map<Long, String> usernames = actorIds.isEmpty() ? Map.of()
				: logs.findActorNames(actorIds).stream()
					.collect(Collectors.toMap(AuditLogRepository.ActorName::getId,
							AuditLogRepository.ActorName::getUsername));
		return entries.stream()
			.map(e -> new AuditLogEntryDto(e.getId(), e.getTimestamp(), e.getActorUserId(),
					e.getActorUserId() == null ? null : usernames.get(e.getActorUserId()), e.getAction(),
					e.getTargetEntity(), e.getTargetId(), AuditOutcome.valueOf(e.getOutcome()), details(e)))
			.toList();
	}

	private Map<String, Object> details(AuditLog entry) {
		String raw = entry.getDetails();
		return raw == null || raw.isBlank() ? Map.of() : json.readValue(raw, DETAILS);
	}

}
