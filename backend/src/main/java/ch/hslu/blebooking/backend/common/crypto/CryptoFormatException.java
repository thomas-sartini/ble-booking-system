package ch.hslu.blebooking.backend.common.crypto;

/**
 * Input that is not valid according to the BLE protocol encodings (docs/api/ble-protocol.md §3.2, §3.3), e.g. padded
 * base64url, a public key that is not a point on P-256 or a signature with {@code r} or {@code s} out of range.
 * Callers that receive the input from a client map it to {@code 400 VALIDATION_ERROR}.
 */
public class CryptoFormatException extends IllegalArgumentException {

	public CryptoFormatException(String message) {
		super(message);
	}

	public CryptoFormatException(String message, Throwable cause) {
		super(message, cause);
	}

}
