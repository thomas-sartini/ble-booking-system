package ch.hslu.blebooking.backend.common.security;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfigurationSource;

import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.common.error.ErrorCode;

/**
 * Security for the whole backend: every endpoint except /auth/** and /invitations/** (accepting an invitation) needs a valid access token (JWT).
 */
@Configuration
@EnableMethodSecurity
class SecurityConfig {

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, CorsConfigurationSource corsConfigurationSource,
			Converter<Jwt, AbstractAuthenticationToken> currentAccount, JsonMapper json) throws Exception {
		http
			.cors(cors -> cors.configurationSource(corsConfigurationSource))
			.csrf(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/auth/**", "/invitations/**").permitAll()
				.requestMatchers("/actuator/health").permitAll()
				// a role is only granted to an ACTIVE account (auth module), so a deactivated account loses all
				// access at once, although its access token stays valid for up to 15 minutes
				.anyRequest().hasAnyRole("STUDENT", "STAFF", "ADMIN"))
			.oauth2ResourceServer(oauth -> oauth
				// role and status from the database, not from the token (auth module)
				.jwt(jwt -> jwt.jwtAuthenticationConverter(currentAccount))
				.accessDeniedHandler((request, response, e) -> inactiveAccount(request, response, json)));
		return http.build();
	}

	@Bean
	JwtDecoder jwtDecoder(@Value("${app.jwt.secret}") String secret) {
		return NimbusJwtDecoder.withSecretKey(accessTokenKey(secret)).build();
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
	}

	/**
	 * The rule above is the only one checked before the controllers, so a denial here means an inactive account. Same
	 * Problem Details as the services answer for an inactive account; role checks of the controllers
	 * ({@code @PreAuthorize}) are answered by the GlobalExceptionHandler.
	 */
	private static void inactiveAccount(HttpServletRequest request, HttpServletResponse response, JsonMapper json)
			throws IOException {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Your account is not active.");
		problem.setInstance(URI.create(request.getRequestURI()));
		problem.setProperty("code", ErrorCode.FORBIDDEN.name());
		response.setStatus(HttpStatus.FORBIDDEN.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		json.writeValue(response.getOutputStream(), problem);
	}

	private static SecretKey accessTokenKey(String secret) {
		byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < 32) {
			throw new IllegalStateException("JWT_SECRET must be at least 32 bytes long");
		}
		return new SecretKeySpec(bytes, "HmacSHA256");
	}

}
