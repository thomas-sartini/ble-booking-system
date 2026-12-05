package ch.hslu.blebooking.backend.common.crypto;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

/**
 * Conversion between the two encodings of an ECDSA P-256 signature:
 * <ul>
 * <li>raw {@code r‖s}, 64 bytes, used everywhere in the BLE protocol outside JWS (docs/api/ble-protocol.md §3.2) and
 * inside JWS ES256 (RFC 7518 §3.4);</li>
 * <li>ASN.1 DER {@code SEQUENCE { INTEGER r, INTEGER s }}, produced and expected by {@code SHA256withECDSA} in
 * {@code java.security}.</li>
 * </ul>
 * Both directions require {@code r} and {@code s} in {@code [1, n−1]} (§3.3). High-S and low-S are both accepted. The
 * DER parser is strict: minimal lengths and integers, no trailing bytes.
 */
public final class EcdsaSignatures {

	/** Length of a raw P-256 signature. */
	public static final int RAW_LENGTH = 64;

	/** Length of the {@code b64u} encoding of a raw signature. */
	public static final int RAW_B64U_LENGTH = 86;

	private static final int HALF = RAW_LENGTH / 2;
	private static final int SEQUENCE = 0x30;
	private static final int INTEGER = 0x02;

	private EcdsaSignatures() {
	}

	/**
	 * Checks that a raw signature has 64 bytes and that {@code r} and {@code s} are in {@code [1, n−1]}.
	 * @throws CryptoFormatException otherwise
	 */
	public static void requireValidRaw(byte[] raw) {
		if (raw == null || raw.length != RAW_LENGTH) {
			throw new CryptoFormatException("signature must be " + RAW_LENGTH + " bytes");
		}
		requireInRange(new BigInteger(1, Arrays.copyOfRange(raw, 0, HALF)), "r");
		requireInRange(new BigInteger(1, Arrays.copyOfRange(raw, HALF, RAW_LENGTH)), "s");
	}

	/**
	 * Verifies an ECDSA P-256 / SHA-256 signature over a signing string (docs/api/ble-protocol.md §4). High-S and
	 * low-S are both accepted (§3.3).
	 * @param publicKey     the signer's key, already checked to be on P-256
	 * @param signingString the exact UTF-8 signing string
	 * @param rawB64u       raw {@code r‖s} as {@code b64u} (86 chars)
	 * @return {@code false} if the signature is malformed ({@code b64u}, length, {@code r} or {@code s} out of range)
	 *         or does not match
	 */
	public static boolean verify(ECPublicKey publicKey, String signingString, String rawB64u) {
		byte[] der;
		try {
			der = rawToDer(Base64Url.decode(rawB64u, RAW_LENGTH));
		}
		catch (CryptoFormatException e) {
			return false;
		}
		try {
			Signature verifier = Signature.getInstance("SHA256withECDSA");
			verifier.initVerify(publicKey);
			verifier.update(signingString.getBytes(StandardCharsets.UTF_8));
			return verifier.verify(der);
		}
		catch (SignatureException e) {
			return false;
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("SHA256withECDSA not available", e);
		}
	}

	/** Converts a raw {@code r‖s} signature (64 bytes) to DER. */
	public static byte[] rawToDer(byte[] raw) {
		requireValidRaw(raw);
		byte[] r = derInteger(new BigInteger(1, Arrays.copyOfRange(raw, 0, HALF)));
		byte[] s = derInteger(new BigInteger(1, Arrays.copyOfRange(raw, HALF, RAW_LENGTH)));
		ByteArrayOutputStream out = new ByteArrayOutputStream(6 + r.length + s.length);
		out.write(SEQUENCE);
		out.write(2 + r.length + 2 + s.length); // at most 70, always short form
		out.write(INTEGER);
		out.write(r.length);
		out.writeBytes(r);
		out.write(INTEGER);
		out.write(s.length);
		out.writeBytes(s);
		return out.toByteArray();
	}

	/** Converts a DER signature to raw {@code r‖s} (64 bytes). */
	public static byte[] derToRaw(byte[] der) {
		if (der == null || der.length < 8) {
			throw new CryptoFormatException("DER signature too short");
		}
		if ((der[0] & 0xff) != SEQUENCE) {
			throw new CryptoFormatException("DER signature must start with SEQUENCE");
		}
		int sequenceLength = der[1] & 0xff;
		if (sequenceLength >= 0x80 || sequenceLength != der.length - 2) {
			throw new CryptoFormatException("DER signature has a wrong length");
		}
		int[] position = { 2 };
		BigInteger r = readInteger(der, position);
		BigInteger s = readInteger(der, position);
		if (position[0] != der.length) {
			throw new CryptoFormatException("DER signature has trailing bytes");
		}
		requireInRange(r, "r");
		requireInRange(s, "s");
		byte[] raw = new byte[RAW_LENGTH];
		P256.writeUnsigned(r, raw, 0);
		P256.writeUnsigned(s, raw, HALF);
		return raw;
	}

	private static BigInteger readInteger(byte[] der, int[] position) {
		int i = position[0];
		if (i + 2 > der.length || (der[i] & 0xff) != INTEGER) {
			throw new CryptoFormatException("DER signature must contain two INTEGERs");
		}
		int length = der[i + 1] & 0xff;
		if (length == 0 || length > HALF + 1 || i + 2 + length > der.length) {
			throw new CryptoFormatException("DER INTEGER has a wrong length");
		}
		byte[] value = Arrays.copyOfRange(der, i + 2, i + 2 + length);
		if ((value[0] & 0x80) != 0) {
			throw new CryptoFormatException("DER INTEGER is negative");
		}
		if (length > 1 && value[0] == 0 && (value[1] & 0x80) == 0) {
			throw new CryptoFormatException("DER INTEGER is not minimally encoded");
		}
		position[0] = i + 2 + length;
		return new BigInteger(1, value);
	}

	private static byte[] derInteger(BigInteger value) {
		return value.toByteArray(); // minimal two's complement, leading 0x00 only when the high bit is set
	}

	private static void requireInRange(BigInteger value, String name) {
		if (value.signum() <= 0 || value.compareTo(P256.order()) >= 0) {
			throw new CryptoFormatException("signature " + name + " out of range [1, n-1]");
		}
	}

}
