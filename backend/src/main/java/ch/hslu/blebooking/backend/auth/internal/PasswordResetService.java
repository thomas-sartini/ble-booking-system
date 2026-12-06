package ch.hslu.blebooking.backend.auth.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.auth.TokenRevocationService;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Password reset by mail (FR-01.05). The token is 32 random bytes, only its hash is stored (table one_time_token,
 * purpose PASSWORD_RESET), it works once and for one hour. Requesting a reset never reveals whether an address is
 * registered.
 */
@Service
public class PasswordResetService {

	static final String PURPOSE = "PASSWORD_RESET";
	static final Duration VALIDITY = Duration.ofHours(1);
	private static final String INVALID = "This link is invalid, expired or has already been used.";

	private final OneTimeTokenRepository tokens;
	private final UserAuthService users;
	private final TokenRevocationService revocation;
	private final PasswordEncoder passwordEncoder;
	private final AccountMailSender mailSender;
	private final AuditTrail audit;
	private final Clock clock;
	private final String webBaseUrl;

	PasswordResetService(OneTimeTokenRepository tokens, UserAuthService users, TokenRevocationService revocation,
			PasswordEncoder passwordEncoder, AccountMailSender mailSender, AuditTrail audit, Clock clock,
			@Value("${app.web.base-url}") String webBaseUrl) {
		this.tokens = tokens;
		this.users = users;
		this.revocation = revocation;
		this.passwordEncoder = passwordEncoder;
		this.mailSender = mailSender;
		this.audit = audit;
		this.clock = clock;
		this.webBaseUrl = webBaseUrl.endsWith("/") ? webBaseUrl.substring(0, webBaseUrl.length() - 1) : webBaseUrl;
	}

	/** Mails (after the commit, asynchronously) a reset link if an ACTIVE user has this email; does nothing otherwise. Earlier links stop working. */
	@Transactional
	public void request(String email) {
		users.findByEmail(email.strip()).filter(u -> u.status() == UserStatus.ACTIVE).ifPresent(user -> {
			Instant now = clock.instant();
			tokens.invalidateOpen(user.id(), PURPOSE, now);
			String token = OpaqueTokens.generate();
			tokens.saveAndFlush(OneTimeToken.create(user.id(), OpaqueTokens.hash(token), PURPOSE,
					now.plus(VALIDITY), null));
			mailSender.sendAfterCommit(AccountMailComposer.passwordReset(user.email(), user.firstName(),
					webBaseUrl + "/reset-password?token=" + token, (int) VALIDITY.toMinutes()));
		});
	}

	/**
	 * Sets the new password, uses the token up and revokes all refresh tokens of the user.
	 * {@code RESET_TOKEN_INVALID} for an unknown, expired or used token, or an account that is not active.
	 */
	@Transactional
	public void reset(String token, String newPassword) {
		Instant now = clock.instant();
		OneTimeToken stored = tokens.findByTokenHashAndPurposeForUpdate(OpaqueTokens.hash(token), PURPOSE)
			.filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(now))
			.orElseThrow(() -> new ApiException(ErrorCode.RESET_TOKEN_INVALID, INVALID));
		Long userId = stored.getUserId();
		users.findById(userId).filter(u -> u.status() == UserStatus.ACTIVE)
			.orElseThrow(() -> new ApiException(ErrorCode.RESET_TOKEN_INVALID, INVALID));

		stored.markUsed(now);
		tokens.saveAndFlush(stored);
		users.updatePassword(userId, passwordEncoder.encode(newPassword));
		// last: the revocation is a bulk update that clears the persistence context
		revocation.revokeAllForUser(userId);
		audit.record(new AuditEntry(userId, "PASSWORD_RESET", "USER", userId, AuditOutcome.SUCCESS, Map.of()));
	}

}
