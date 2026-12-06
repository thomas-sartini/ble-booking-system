package ch.hslu.blebooking.backend.auth;

import static org.springframework.http.HttpStatus.ACCEPTED;
import static org.springframework.http.HttpStatus.NO_CONTENT;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ch.hslu.blebooking.backend.auth.dto.LoginRequest;
import ch.hslu.blebooking.backend.auth.dto.LoginResponse;
import ch.hslu.blebooking.backend.auth.dto.LogoutRequest;
import ch.hslu.blebooking.backend.auth.dto.RefreshTokenRequest;
import ch.hslu.blebooking.backend.auth.dto.RefreshTokenResponse;
import ch.hslu.blebooking.backend.auth.dto.PasswordResetRequest;
import ch.hslu.blebooking.backend.auth.dto.ResetPasswordRequest;
import ch.hslu.blebooking.backend.auth.internal.AuthService;
import ch.hslu.blebooking.backend.auth.internal.PasswordResetService;
import jakarta.validation.Valid;

/**
 * Authentication endpoints for web and mobile login/logout/refresh.
 * No authentication required (endpoints under /auth/** are permitted by SecurityConfig).
 */
@RestController
@RequestMapping("/auth")
class AuthController {

	private final AuthService authService;
	private final PasswordResetService passwordReset;

	AuthController(AuthService authService, PasswordResetService passwordReset) {
		this.authService = authService;
		this.passwordReset = passwordReset;
	}

	/**
	 * Login with email or username.
	 * Returns access token, refresh token and user details.
	 * Returns 401 AUTHENTICATION_FAILED for any failure (generic error, no hints).
	 */
	@PostMapping("/login")
	LoginResponse login(@RequestBody @Valid LoginRequest request) {
		return authService.login(request.identifier(), request.password());
	}

	/**
	 * Refresh an access token using a refresh token (mobile and web).
	 * Implements token rotation: returns new access token and new refresh token.
	 * The old refresh token is revoked.
	 * Returns 401 INVALID_REFRESH_TOKEN for any failure (expired, revoked, invalid).
	 */
	@PostMapping("/refresh")
	RefreshTokenResponse refresh(@RequestBody @Valid RefreshTokenRequest request) {
		return authService.refreshAccessToken(request.refreshToken());
	}

	/**
	 * Logout by revoking a refresh token.
	 * Always returns 204 (even if token doesn't exist) to prevent information leakage.
	 */
	@PostMapping("/logout")
	@ResponseStatus(NO_CONTENT)
	void logout(@RequestBody @Valid LogoutRequest request) {
		authService.logout(request.refreshToken());
	}

	/**
	 * Request a password reset mail. Always 202, whether the email is registered or not, so the endpoint cannot be used
	 * to find out who has an account.
	 */
	@PostMapping("/password-reset")
	@ResponseStatus(ACCEPTED)
	void requestPasswordReset(@RequestBody @Valid PasswordResetRequest request) {
		passwordReset.request(request.email());
	}

	/**
	 * Set a new password with the token from the mail and revoke all refresh tokens of the user.
	 * Returns 410 RESET_TOKEN_INVALID for an unknown, expired or used token.
	 */
	@PostMapping("/password-reset/{token}")
	@ResponseStatus(NO_CONTENT)
	void resetPassword(@PathVariable String token, @RequestBody @Valid ResetPasswordRequest request) {
		passwordReset.reset(token, request.password());
	}

}
