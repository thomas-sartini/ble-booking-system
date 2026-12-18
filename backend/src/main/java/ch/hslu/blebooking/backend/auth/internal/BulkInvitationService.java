package ch.hslu.blebooking.backend.auth.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Service;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.auth.dto.BulkInvitationRequest;
import ch.hslu.blebooking.backend.auth.dto.BulkInvitationResponse;
import ch.hslu.blebooking.backend.auth.dto.BulkInvitationResponse.Status;
import ch.hslu.blebooking.backend.auth.dto.CreateInvitationRequest;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.user.Role;

/**
 * Invites many addresses at once (FR-01.01). Every row is its own invitation, created by
 * {@link InvitationService#create} in its own transaction with the same rules as a single invitation: a bad row, an
 * address that is already registered or a repeated address only fails that row, the other rows are still invited and
 * the answer tells for each row what happened. This service has no transaction of its own, on purpose: one
 * transaction around all rows would roll back every invitation, and every mail would wait for the last row.
 * <p>
 * Inviting an address again replaces its open invitation, exactly as for a single invitation, so uploading the same
 * file twice sends new links and the earlier ones stop working.
 */
@Service
public class BulkInvitationService {

	private final InvitationService invitations;
	private final Validator validator;
	private final AuditTrail audit;

	BulkInvitationService(InvitationService invitations, Validator validator, AuditTrail audit) {
		this.invitations = invitations;
		this.validator = validator;
		this.audit = audit;
	}

	/**
	 * Audited once as INVITATIONS_BULK_CREATED with the counts; every invitation has its own INVITATION_CREATED entry.
	 * The summary has no addresses, like the other entries of the audit log.
	 */
	public BulkInvitationResponse create(long actorId, List<BulkInvitationRequest.Row> rows) {
		Set<String> seen = new HashSet<>();
		List<BulkInvitationResponse.Row> results = new ArrayList<>(rows.size());
		int created = 0;
		for (BulkInvitationRequest.Row row : rows) {
			BulkInvitationResponse.Row result = invite(actorId, results.size() + 1, row, seen);
			if (result.status() == Status.CREATED) {
				created++;
			}
			results.add(result);
		}
		audit.record(new AuditEntry(actorId, "INVITATIONS_BULK_CREATED", "INVITATION", null, AuditOutcome.SUCCESS,
				Map.of("rows", rows.size(), "created", created, "failed", rows.size() - created)));
		return new BulkInvitationResponse(created, rows.size() - created, results);
	}

	private BulkInvitationResponse.Row invite(long actorId, int position, BulkInvitationRequest.Row row,
			Set<String> seen) {
		String email = row.email() == null ? "" : row.email().strip().toLowerCase(Locale.ROOT);
		Role role = role(row.role());

		String problem = problem(email, role);
		if (problem != null) {
			return new BulkInvitationResponse.Row(position, email, role, Status.INVALID, problem);
		}
		if (!seen.add(email)) {
			return new BulkInvitationResponse.Row(position, email, role, Status.DUPLICATE,
					"This address is in an earlier row. Only the first one counts.");
		}
		try {
			invitations.create(actorId, email, role);
		}
		catch (ApiException e) {
			if (e.code() != ErrorCode.USER_EXISTS) {
				throw e;
			}
			return new BulkInvitationResponse.Row(position, email, role, Status.USER_EXISTS,
					"A user with this email address already exists.");
		}
		return new BulkInvitationResponse.Row(position, email, role, Status.CREATED, null);
	}

	/** {@code null} if the row is fine: the same rules as for a single invitation. */
	private String problem(String email, Role role) {
		Set<String> invalid = new TreeSet<>();
		for (ConstraintViolation<CreateInvitationRequest> v : validator.validate(new CreateInvitationRequest(email, role))) {
			invalid.add(v.getPropertyPath().toString());
		}
		List<String> problems = new ArrayList<>();
		if (invalid.contains("email")) {
			problems.add("The email address is not valid.");
		}
		if (invalid.contains("role")) {
			problems.add("The role must be STUDENT, STAFF or ADMIN.");
		}
		return problems.isEmpty() ? null : String.join(" ", problems);
	}

	private static Role role(String value) {
		if (value == null) {
			return null;
		}
		try {
			return Role.valueOf(value.strip().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException e) {
			return null;
		}
	}

}
