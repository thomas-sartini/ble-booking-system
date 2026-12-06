package ch.hslu.blebooking.backend.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.auth.dto.AcceptInvitationRequest;
import ch.hslu.blebooking.backend.auth.dto.InvitationDto;
import ch.hslu.blebooking.backend.auth.dto.InvitationInfoDto;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import ch.hslu.blebooking.backend.user.Role;
import ch.hslu.blebooking.backend.user.UserDto;
import ch.hslu.blebooking.backend.user.UserManagementService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Invitations (FR-01.01): an admin invites an email address with a role, the invited person sets username and password
 * through the link in the mail. The token is 32 random bytes, only its hash is stored, it works once and for 72 hours.
 * Every failure of the public endpoints is the same {@code INVITATION_INVALID}, so a caller cannot tell why.
 */
@Service
public class InvitationService {

	static final Duration VALIDITY = Duration.ofHours(72);
	private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
	private static final String INVALID = "This invitation is invalid, expired or has already been used.";

	private final InvitationRepository invitations;
	private final UserManagementService users;
	private final PasswordEncoder passwordEncoder;
	private final AccountMailSender mailSender;
	private final AuditTrail audit;
	private final Clock clock;
	private final String webBaseUrl;

	InvitationService(InvitationRepository invitations, UserManagementService users, PasswordEncoder passwordEncoder,
			AccountMailSender mailSender, AuditTrail audit, Clock clock, @Value("${app.web.base-url}") String webBaseUrl) {
		this.invitations = invitations;
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.mailSender = mailSender;
		this.audit = audit;
		this.clock = clock;
		this.webBaseUrl = webBaseUrl.endsWith("/") ? webBaseUrl.substring(0, webBaseUrl.length() - 1) : webBaseUrl;
	}

	/**
	 * Creates an invitation and mails the link after the commit, asynchronously (see {@link AccountMailSender}). An earlier open invitation for the
	 * same address is revoked. A failing mail does not undo the invitation; it is audited as {@code MAIL_FAILED}.
	 */
	@Transactional
	public InvitationDto create(long actorId, String email, Role role) {
		String address = email.strip().toLowerCase();
		if (users.emailExists(address)) {
			throw new ApiException(ErrorCode.USER_EXISTS, "A user with this email address already exists.");
		}
		Instant now = clock.instant();
		for (Invitation earlier : invitations.findUnusedForEmail(address)) {
			earlier.revoke(now);
			audit.record(new AuditEntry(actorId, "INVITATION_REVOKED", "INVITATION", earlier.getId(),
					AuditOutcome.SUCCESS, Map.of("reason", "REPLACED")));
		}

		String token = OpaqueTokens.generate();
		Invitation invitation = invitations.saveAndFlush(
				new Invitation(address, role, OpaqueTokens.hash(token), now.plus(VALIDITY), actorId));
		audit.record(new AuditEntry(actorId, "INVITATION_CREATED", "INVITATION", invitation.getId(),
				AuditOutcome.SUCCESS, Map.of("role", role.name(), "expiresAt", invitation.getExpiresAt().toString())));

		mailSender.sendAfterCommit(AccountMailComposer.invitation(address, role,
				webBaseUrl + "/register?token=" + token, (int) VALIDITY.toHours()));
		return toDto(invitations.findById(invitation.getId()).orElseThrow());
	}

	@Transactional(readOnly = true)
	public PageResult<InvitationDto> listOpen(int page, int size) {
		var request = Paging.request(page, size, NEWEST_FIRST);
		Page<Invitation> open = invitations.findOpen(clock.instant(), request);
		return PageResult.of(open, list -> list.stream().map(InvitationService::toDto).toList());
	}

	/** {@code NOT_FOUND} if the invitation does not exist or is not open any more. */
	@Transactional
	public void revoke(long actorId, long invitationId) {
		Instant now = clock.instant();
		Invitation invitation = invitations.findById(invitationId).filter(i -> i.isOpen(now))
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Invitation not found."));
		invitation.revoke(now);
		audit.record(new AuditEntry(actorId, "INVITATION_REVOKED", "INVITATION", invitationId, AuditOutcome.SUCCESS,
				Map.of("reason", "REVOKED_BY_ADMIN")));
	}

	/** Email and role of an open invitation. {@code INVITATION_INVALID} otherwise. */
	@Transactional(readOnly = true)
	public InvitationInfoDto describe(String token) {
		Invitation invitation = invitations.findByTokenHash(OpaqueTokens.hash(token))
			.filter(i -> i.isOpen(clock.instant()))
			.orElseThrow(() -> new ApiException(ErrorCode.INVITATION_INVALID, INVALID));
		return new InvitationInfoDto(invitation.getEmail(), invitation.getRole());
	}

	/**
	 * Creates the user of the invitation and uses the invitation up. {@code INVITATION_INVALID} for an unknown, expired,
	 * revoked or used token, {@code USER_EXISTS} if the email or the username is taken in the meantime.
	 */
	@Transactional
	public UserDto accept(String token, AcceptInvitationRequest request) {
		Instant now = clock.instant();
		Invitation invitation = invitations.findByTokenHashForUpdate(OpaqueTokens.hash(token))
			.filter(i -> i.isOpen(now))
			.orElseThrow(() -> new ApiException(ErrorCode.INVITATION_INVALID, INVALID));
		String username = request.username().strip();
		if (users.emailExists(invitation.getEmail())) {
			throw new ApiException(ErrorCode.USER_EXISTS, "A user with this email address already exists.");
		}
		if (users.usernameExists(username)) {
			throw new ApiException(ErrorCode.USER_EXISTS, "This username is already taken.");
		}

		long userId;
		try {
			userId = users.createUser(invitation.getEmail(), username, passwordEncoder.encode(request.password()),
					invitation.getRole(), UserStatus.ACTIVE, request.firstName().strip(), request.lastName().strip());
		}
		catch (DataIntegrityViolationException e) {
			// someone registered the same email or username between the check and the insert
			throw new ApiException(ErrorCode.USER_EXISTS, "This email address or username is already taken.");
		}
		invitation.markUsed(now);
		audit.record(new AuditEntry(userId, "INVITATION_ACCEPTED", "INVITATION", invitation.getId(),
				AuditOutcome.SUCCESS, Map.of("role", invitation.getRole().name(), "userId", userId)));
		return users.getUserById(userId).orElseThrow();
	}

	private static InvitationDto toDto(Invitation i) {
		return new InvitationDto(i.getId(), i.getEmail(), i.getRole(), i.getCreatedAt(), i.getExpiresAt());
	}

}
