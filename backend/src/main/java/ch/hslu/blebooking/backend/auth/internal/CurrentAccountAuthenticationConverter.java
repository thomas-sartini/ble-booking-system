package ch.hslu.blebooking.backend.auth.internal;

import java.util.List;
import java.util.Optional;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.user.AuthUserDetails;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Turns a valid access token into the authentication of a request, using the account as it is now rather than as it
 * was when the token was issued. An access token lives up to 15 minutes; without this check a deactivated admin could
 * keep using the admin API, and a demoted admin keep the ADMIN role, until the token expires.
 * <p>
 * The role comes from the database and replaces the token's {@code role} claim, so controllers that read the claim see
 * the current role as well. Only an ACTIVE account gets its role as authority: a deactivated or deleted account is
 * authenticated without any authority, so every role-protected endpoint answers {@code 403}, and the services keep
 * answering {@code 403 FORBIDDEN "Your account is not active."} as before. Costs one primary-key lookup per request.
 */
@Component
class CurrentAccountAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

	private final UserAuthService users;

	CurrentAccountAuthenticationConverter(UserAuthService users) {
		this.users = users;
	}

	@Override
	public AbstractAuthenticationToken convert(Jwt jwt) {
		Optional<AuthUserDetails> user = userId(jwt.getSubject()).flatMap(users::findById);
		if (user.isEmpty()) {
			return new JwtAuthenticationToken(jwt, List.of(), jwt.getSubject());
		}
		String role = user.get().role().name();
		Jwt current = role.equals(jwt.getClaimAsString("role")) ? jwt
				: Jwt.withTokenValue(jwt.getTokenValue())
					.headers(headers -> headers.putAll(jwt.getHeaders()))
					.claims(claims -> {
						claims.putAll(jwt.getClaims());
						claims.put("role", role);
					})
					.build();
		List<GrantedAuthority> authorities = user.get().status() == UserStatus.ACTIVE
				? List.of(new SimpleGrantedAuthority("ROLE_" + role))
				: List.of();
		return new JwtAuthenticationToken(current, authorities, jwt.getSubject());
	}

	private static Optional<Long> userId(String subject) {
		try {
			return Optional.of(Long.parseLong(subject));
		}
		catch (NumberFormatException e) {
			return Optional.empty();
		}
	}

}
