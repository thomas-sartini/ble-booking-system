package ch.hslu.blebooking.backend.common.crypto;

import java.util.Arrays;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Strict base64url without padding ({@code b64u}, docs/api/ble-protocol.md §3.2).
 * <p>
 * The decoder rejects padding ({@code =}), {@code +}, {@code /}, whitespace, impossible lengths and non-canonical
 * encodings (unused trailing bits not zero), so every byte array has exactly one accepted string.
 */
public final class Base64Url {

	private static final Pattern ALPHABET = Pattern.compile("[A-Za-z0-9_-]*");
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private Base64Url() {
	}

	public static String encode(byte[] bytes) {
		return ENCODER.encodeToString(bytes);
	}

	/**
	 * Decodes a strict {@code b64u} string.
	 * @throws CryptoFormatException if the value is null or not strict base64url without padding
	 */
	public static byte[] decode(String value) {
		if (value == null) {
			throw new CryptoFormatException("b64u value is missing");
		}
		if (!ALPHABET.matcher(value).matches()) {
			throw new CryptoFormatException("b64u value contains characters outside the base64url alphabet");
		}
		if (value.length() % 4 == 1) {
			throw new CryptoFormatException("b64u value has an impossible length");
		}
		byte[] bytes;
		try {
			bytes = DECODER.decode(value);
		}
		catch (IllegalArgumentException e) {
			throw new CryptoFormatException("b64u value cannot be decoded", e);
		}
		if (!ENCODER.encodeToString(bytes).equals(value)) {
			throw new CryptoFormatException("b64u value is not canonical");
		}
		return bytes;
	}

	/**
	 * Decodes a strict {@code b64u} string that must contain exactly {@code length} bytes.
	 */
	public static byte[] decode(String value, int length) {
		byte[] bytes = decode(value);
		if (bytes.length != length) {
			Arrays.fill(bytes, (byte) 0);
			throw new CryptoFormatException("b64u value must contain " + length + " bytes");
		}
		return bytes;
	}

}
