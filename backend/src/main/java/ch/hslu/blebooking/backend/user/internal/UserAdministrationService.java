package ch.hslu.blebooking.backend.user.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.criteria.Predicate;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import ch.hslu.blebooking.backend.user.AccountStatus;
import ch.hslu.blebooking.backend.user.AdminUserDto;
import ch.hslu.blebooking.backend.user.AdminUserFilter;
import ch.hslu.blebooking.backend.user.Role;
import ch.hslu.blebooking.backend.user.UpdateUserRequest;
import ch.hslu.blebooking.backend.user.UserAdministration;
import ch.hslu.blebooking.backend.user.UserDeactivated;
import ch.hslu.blebooking.backend.user.UserStatus;

@Service
class UserAdministrationService implements UserAdministration {

	private static final Sort ORDER = Sort.by("lastName", "firstName", "id");
	private static final int MAX_NAME_LENGTH = 50;

	private final UserRepository users;
	private final AuditTrail audit;
	private final ApplicationEventPublisher events;

	UserAdministrationService(UserRepository users, AuditTrail audit, ApplicationEventPublisher events) {
		this.users = users;
		this.audit = audit;
		this.events = events;
	}

	@Override
	@Transactional(readOnly = true)
	public PageResult<AdminUserDto> search(AdminUserFilter filter, int page, int size) {
		var request = Paging.request(page, size, ORDER);
		Page<User> result = users.findAll(matching(filter), request);
		return PageResult.of(result, list -> list.stream().map(UserAdministrationService::toDto).toList());
	}

	@Override
	@Transactional
	public AdminUserDto update(long actorId, long userId, UpdateUserRequest request) {
		// Serializes all account changes, so two admins cannot demote each other at the same time.
		List<User> activeAdmins = users.lockByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE);
		User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "User not found."));

		String firstName = name(request.firstName(), "firstName");
		String lastName = name(request.lastName(), "lastName");
		if (request.status() == AccountStatus.INVITED) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be ACTIVE or DEACTIVATED.");
		}
		UserStatus newStatus = request.status() == null ? user.getStatus() : request.status().toUserStatus();
		Role newRole = request.role() == null ? user.getRole() : request.role();

		boolean wasActiveAdmin = user.getRole() == Role.ADMIN && user.getStatus() == UserStatus.ACTIVE;
		boolean staysActiveAdmin = newRole == Role.ADMIN && newStatus == UserStatus.ACTIVE;
		if (wasActiveAdmin && !staysActiveAdmin) {
			if (actorId == userId) {
				throw new ApiException(ErrorCode.SELF_CHANGE_FORBIDDEN,
						"You cannot deactivate or demote your own account.");
			}
			if (activeAdmins.stream().noneMatch(a -> !a.getId().equals(userId))) {
				throw new ApiException(ErrorCode.LAST_ADMIN, "The last active admin cannot be deactivated or demoted.");
			}
		}
		if (actorId == userId && newStatus == UserStatus.DISABLED) {
			throw new ApiException(ErrorCode.SELF_CHANGE_FORBIDDEN, "You cannot deactivate or demote your own account.");
		}

		Map<String, Object> changes = new LinkedHashMap<>();
		if (firstName != null && !firstName.equals(user.getFirstName())) {
			user.setFirstName(firstName);
			changes.put("firstName", true);
		}
		if (lastName != null && !lastName.equals(user.getLastName())) {
			user.setLastName(lastName);
			changes.put("lastName", true);
		}
		if (newRole != user.getRole()) {
			changes.put("role", Map.of("from", user.getRole().name(), "to", newRole.name()));
			user.setRole(newRole);
		}
		boolean deactivated = newStatus == UserStatus.DISABLED && user.getStatus() != UserStatus.DISABLED;
		boolean statusChanged = newStatus != user.getStatus();
		if (statusChanged) {
			user.setStatus(newStatus);
		}
		if (changes.isEmpty() && !statusChanged) {
			return toDto(user);
		}

		// Flush before the event: the token revocation is a bulk update that clears the persistence context.
		users.saveAndFlush(user);
		if (deactivated) {
			audit.record(new AuditEntry(actorId, "USER_DEACTIVATED", "USER", userId, AuditOutcome.SUCCESS, Map.of()));
			events.publishEvent(new UserDeactivated(userId));
		}
		else if (statusChanged) {
			changes.put("status", AccountStatus.of(newStatus).name());
		}
		if (!changes.isEmpty()) {
			audit.record(new AuditEntry(actorId, "USER_UPDATED", "USER", userId, AuditOutcome.SUCCESS, details(changes)));
		}
		return toDto(user);
	}

	/** Field names and role change only; names are personal data and stay out of the audit log. */
	private static Map<String, Object> details(Map<String, Object> changes) {
		Map<String, Object> details = new LinkedHashMap<>(changes);
		details.put("fields", new ArrayList<>(changes.keySet()));
		return details;
	}

	private static String name(String value, String field) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					field + " must be between 1 and " + MAX_NAME_LENGTH + " characters.");
		}
		return trimmed;
	}

	private static Specification<User> matching(AdminUserFilter f) {
		return (root, query, cb) -> {
			List<Predicate> where = new ArrayList<>();
			if (f.role() != null) {
				where.add(cb.equal(root.get("role"), f.role()));
			}
			if (f.status() != null) {
				where.add(cb.equal(root.get("status"), f.status().toUserStatus()));
			}
			if (f.query() != null) {
				String pattern = "%" + escapeLike(f.query().toLowerCase()) + "%";
				where.add(cb.or(
						cb.like(cb.lower(root.get("email")), pattern, '\\'),
						cb.like(cb.lower(root.get("username")), pattern, '\\'),
						cb.like(cb.lower(root.get("firstName")), pattern, '\\'),
						cb.like(cb.lower(root.get("lastName")), pattern, '\\')));
			}
			return cb.and(where.toArray(Predicate[]::new));
		};
	}

	private static String escapeLike(String text) {
		return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private static AdminUserDto toDto(User user) {
		return new AdminUserDto(user.getId(), user.getEmail(), user.getUsername(), user.getFirstName(),
				user.getLastName(), user.getRole(), AccountStatus.of(user.getStatus()), user.getCreatedAt());
	}

}
