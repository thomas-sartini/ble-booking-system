package ch.hslu.blebooking.backend.common.crypto;

/**
 * A backend-signed JWS was rejected: wrong format, header, {@code kid}, signature or payload. The message names the
 * failed check only, never the token.
 */
public class JwsVerificationException extends RuntimeException {

	public JwsVerificationException(String message) {
		super(message);
	}

	public JwsVerificationException(String message, Throwable cause) {
		super(message, cause);
	}

}
