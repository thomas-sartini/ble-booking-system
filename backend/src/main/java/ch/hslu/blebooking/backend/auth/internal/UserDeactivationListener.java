package ch.hslu.blebooking.backend.auth.internal;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.auth.TokenRevocationService;
import ch.hslu.blebooking.backend.user.UserDeactivated;

/**
 * Revokes all refresh tokens of a deactivated account. A plain, synchronous listener on purpose: it runs in the
 * transaction of the deactivation, so both are committed together.
 */
@Component
class UserDeactivationListener {

	private final TokenRevocationService revocation;

	UserDeactivationListener(TokenRevocationService revocation) {
		this.revocation = revocation;
	}

	@EventListener
	void on(UserDeactivated event) {
		revocation.revokeAllForUser(event.userId());
	}

}
