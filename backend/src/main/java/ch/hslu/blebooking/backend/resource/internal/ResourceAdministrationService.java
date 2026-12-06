package ch.hslu.blebooking.backend.resource.internal;

import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.common.config.BookingProperties;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import ch.hslu.blebooking.backend.resource.AdminResourceDetails;
import ch.hslu.blebooking.backend.resource.AdminResourceSummary;
import ch.hslu.blebooking.backend.resource.AdminResourceTerminal;
import ch.hslu.blebooking.backend.resource.AdminWindow;
import ch.hslu.blebooking.backend.resource.ResourceAdministration;
import ch.hslu.blebooking.backend.resource.ResourceDeactivated;
import ch.hslu.blebooking.backend.resource.ResourceRequest;
import ch.hslu.blebooking.backend.resource.ResourceStatus;
import ch.hslu.blebooking.backend.resource.ResourceStatusResult;
import ch.hslu.blebooking.backend.resource.TerminalStatus;
import ch.hslu.blebooking.backend.resource.UpdateResourceStatusRequest;

/**
 * Resource CRUD without delete and the ACTIVE/INACTIVE switch (FR-03.01, FR-03.02). Changes lock the resource row, so
 * two admins changing the same resource run one after the other. The audit entry is written in the same transaction.
 * <p>
 * Existing bookings keep their {@code locked_price}: a new price is only read when a booking is created.
 */
@Service
class ResourceAdministrationService implements ResourceAdministration {

	private static final Logger log = LoggerFactory.getLogger(ResourceAdministrationService.class);

	private static final Sort BY_NAME = Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"));
	private static final String TARGET = "RESOURCE";

	private final ResourceRepository resources;
	private final AvailabilityRepository availabilities;
	private final TerminalRepository terminals;
	private final ResourceRequestValidator validator;
	private final BookingProperties bookingProperties;
	private final AuditTrail audit;
	private final ApplicationEventPublisher events;
	private final Clock clock;

	ResourceAdministrationService(ResourceRepository resources, AvailabilityRepository availabilities,
			TerminalRepository terminals, ResourceRequestValidator validator, BookingProperties bookingProperties,
			AuditTrail audit, ApplicationEventPublisher events, Clock clock) {
		this.resources = resources;
		this.availabilities = availabilities;
		this.terminals = terminals;
		this.validator = validator;
		this.bookingProperties = bookingProperties;
		this.audit = audit;
		this.events = events;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public PageResult<AdminResourceSummary> search(ResourceStatus status, String q, int page, int size) {
		var request = Paging.request(page, size, BY_NAME);
		return PageResult.of(resources.findAll(matching(status, q), request), this::toSummaries);
	}

	@Override
	@Transactional(readOnly = true)
	public AdminResourceDetails get(long id) {
		return details(find(id));
	}

	@Override
	@Transactional
	public AdminResourceDetails create(long adminUserId, ResourceRequest request) {
		ValidResource valid = validator.validate(request);
		Resource resource = resources.save(new Resource(valid.name(), valid.description(), valid.pricePerHour(),
				ResourceStatus.ACTIVE, valid.type(), valid.position()));
		saveWindows(resource.getId(), valid);
		log.info("Resource {} created", resource.getId());
		audited(adminUserId, "RESOURCE_CREATED", resource.getId(),
				Map.of("name", valid.name(), "type", valid.type().name(), "pricePerHour",
						valid.pricePerHour().toPlainString(), "windows", valid.windows().size()));
		return details(resource);
	}

	@Override
	@Transactional
	public AdminResourceDetails update(long adminUserId, long id, ResourceRequest request) {
		ValidResource valid = validator.validate(request);
		Resource resource = lock(id);
		String previousPrice = price(resource);
		resource.update(valid.name(), valid.description(), valid.pricePerHour(), valid.type(), valid.position());
		availabilities.deleteByResourceId(id);
		availabilities.flush();
		saveWindows(id, valid);
		log.info("Resource {} updated", id);
		audited(adminUserId, "RESOURCE_UPDATED", id,
				Map.of("name", valid.name(), "type", valid.type().name(), "previousPricePerHour", previousPrice,
						"pricePerHour", valid.pricePerHour().toPlainString(), "windows", valid.windows().size()));
		return details(resource);
	}

	@Override
	@Transactional
	public ResourceStatusResult updateStatus(long adminUserId, long id, UpdateResourceStatusRequest request) {
		ResourceStatus target = parseStatus(request);
		Resource resource = lock(id);
		ResourceStatus current = resource.getStatus();
		if (current == target) {
			return new ResourceStatusResult(id, current, 0);
		}
		resource.setStatus(target);
		int cancelled = 0;
		if (target == ResourceStatus.INACTIVE) {
			ResourceDeactivated event = new ResourceDeactivated(id, clock.instant());
			events.publishEvent(event);
			cancelled = event.cancelledBookings();
		}
		log.info("Resource {} status changed from {} to {}, {} bookings cancelled", id, current, target, cancelled);
		audited(adminUserId, "RESOURCE_STATUS_CHANGED", id,
				Map.of("from", current.name(), "to", target.name(), "cancelledBookings", cancelled));
		return new ResourceStatusResult(id, target, cancelled);
	}

	// --- helpers ---

	private static Specification<Resource> matching(ResourceStatus status, String q) {
		return (root, query, cb) -> {
			List<Predicate> where = new ArrayList<>();
			if (status != null) {
				where.add(cb.equal(root.get("status"), status));
			}
			if (q != null && !q.isBlank()) {
				String escaped = q.strip().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
				where.add(cb.like(cb.lower(root.get("name")), "%" + escaped + "%", '\\'));
			}
			return cb.and(where.toArray(Predicate[]::new));
		};
	}

	private Resource find(long id) {
		return resources.findById(id).orElseThrow(ResourceAdministrationService::notFound);
	}

	private Resource lock(long id) {
		return resources.lockById(id).orElseThrow(ResourceAdministrationService::notFound);
	}

	private void saveWindows(long resourceId, ValidResource valid) {
		for (ValidResource.Window w : valid.windows()) {
			// D2: 0 = Monday ... 6 = Sunday
			availabilities.save(new Availability(resourceId, (short) (w.dayOfWeek().getValue() - 1), w.start(),
					w.end(), w.permittedRole()));
		}
	}

	private List<AdminResourceSummary> toSummaries(List<Resource> page) {
		Map<Long, AdminResourceTerminal> byResource = page.isEmpty() ? Map.of() : terminals
			.findByResourceIdInAndStatusNot(page.stream().map(Resource::getId).toList(), TerminalStatus.REMOVED)
			.stream()
			.collect(Collectors.toMap(Terminal::getResourceId, t -> new AdminResourceTerminal(t.getId(), t.getStatus()),
					(a, b) -> a));
		return page.stream()
			.map(r -> new AdminResourceSummary(r.getId(), r.getName(), r.getDescription(), r.getType(),
					r.getPosition(), price(r), r.getStatus(), byResource.get(r.getId())))
			.toList();
	}

	private AdminResourceDetails details(Resource r) {
		AdminResourceTerminal terminal = terminals
			.findByResourceIdInAndStatusNot(List.of(r.getId()), TerminalStatus.REMOVED).stream()
			.findFirst()
			.map(t -> new AdminResourceTerminal(t.getId(), t.getStatus()))
			.orElse(null);
		List<AdminWindow> windows = availabilities.findByResourceId(r.getId()).stream()
			.map(a -> new AdminWindow(DayOfWeek.of(a.getDayOfWeek() + 1), a.getStartTime(), a.getEndTime(),
					a.getPermittedRole()))
			.sorted(Comparator.comparing(AdminWindow::dayOfWeek)
				.thenComparing(AdminWindow::start)
				.thenComparing(AdminWindow::permittedRole))
			.toList();
		return new AdminResourceDetails(r.getId(), r.getName(), r.getDescription(), r.getType(), r.getPosition(),
				price(r), r.getStatus(), bookingProperties.zone().getId(), terminal, windows);
	}

	private static ResourceStatus parseStatus(UpdateResourceStatusRequest request) {
		String status = request == null ? null : request.status();
		for (ResourceStatus candidate : ResourceStatus.values()) {
			if (candidate.name().equals(status)) {
				return candidate;
			}
		}
		throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be ACTIVE or INACTIVE.");
	}

	private void audited(long adminUserId, String action, long resourceId, Map<String, Object> details) {
		audit.record(new AuditEntry(adminUserId, action, TARGET, resourceId, AuditOutcome.SUCCESS, details));
	}

	private static String price(Resource r) {
		return r.getPricePerHour().setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	private static ApiException notFound() {
		return new ApiException(ErrorCode.NOT_FOUND, "Resource not found.");
	}

}
