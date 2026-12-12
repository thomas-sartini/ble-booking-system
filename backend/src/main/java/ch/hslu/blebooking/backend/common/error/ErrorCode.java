package ch.hslu.blebooking.backend.common.error;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Error codes returned in the "code" field of every error response.
 */
public enum ErrorCode {

	VALIDATION_ERROR(HttpStatus.BAD_REQUEST),
	INVALID_RECEIPT(HttpStatus.BAD_REQUEST),
	AUTHENTICATION_FAILED(HttpStatus.UNAUTHORIZED),
	INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED),
	UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
	FORBIDDEN(HttpStatus.FORBIDDEN),
	NOT_FOUND(HttpStatus.NOT_FOUND),
	BOOKING_OVERLAP(HttpStatus.CONFLICT),
	INVALID_STATUS(HttpStatus.CONFLICT),
	OUTSIDE_AVAILABILITY(HttpStatus.CONFLICT),
	/** A BOOKED booking can no longer be extended or cancelled: the check-in window (start − 10 min) has opened. */
	CHANGE_WINDOW_CLOSED(HttpStatus.CONFLICT),
	/** The device key is registered by another user (docs/api/ble-protocol.md §12.1). */
	DEVICE_EXISTS(HttpStatus.CONFLICT),
	/** The device is unknown, foreign or revoked when a ticket is requested (§12.2). */
	DEVICE_REVOKED(HttpStatus.CONFLICT),
	/** The resource already has an ACTIVE or INACTIVE terminal (§12.4, D-S8). */
	TERMINAL_EXISTS(HttpStatus.CONFLICT),
	/** A ticket was requested for a booking that is not BOOKED (§12.2). */
	BOOKING_NOT_ACTIVE(HttpStatus.CONFLICT),
	/** A ticket was requested outside start − 10 min … end − 10 min (§12.2, D-S3). */
	OUTSIDE_CHECKIN_WINDOW(HttpStatus.CONFLICT),
	/** The booked resource has no ACTIVE terminal (§12.2). */
	NO_TERMINAL(HttpStatus.CONFLICT),
	/** The email or username is already registered (invitations, accepting an invitation). */
	USER_EXISTS(HttpStatus.CONFLICT),
	/** An admin tried to deactivate or demote themselves. */
	SELF_CHANGE_FORBIDDEN(HttpStatus.CONFLICT),
	/** The change would leave the system without an active admin. */
	LAST_ADMIN(HttpStatus.CONFLICT),
	/** The invitation token is unknown, expired, revoked or already used. */
	INVITATION_INVALID(HttpStatus.GONE),
	/** The password reset token is unknown, expired or already used. */
	RESET_TOKEN_INVALID(HttpStatus.GONE),
	TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

	private final HttpStatus status;

	ErrorCode(HttpStatus status) {
		this.status = status;
	}

	public HttpStatus status() {
		return status;
	}

	/** Code for errors that Spring creates itself, e.g. an unknown path (404). */
	static String forStatus(HttpStatusCode status) {
		return switch (status.value()) {
			case 400 -> VALIDATION_ERROR.name();
			case 401 -> UNAUTHORIZED.name();  // Spring's default, not AUTHENTICATION_FAILED
			case 403 -> FORBIDDEN.name();
			case 404 -> NOT_FOUND.name();
			case 500 -> INTERNAL_ERROR.name();
			default -> {
				HttpStatus known = HttpStatus.resolve(status.value());
				yield known != null ? known.name() : INTERNAL_ERROR.name();
			}
		};
	}

}
