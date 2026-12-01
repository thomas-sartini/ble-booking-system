package ch.hslu.blebooking.backend.common.crypto;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EllipticCurve;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.spec.ECNamedCurveParameterSpec;

/**
 * NIST P-256 (secp256r1) keys as the BLE protocol encodes them (docs/api/ble-protocol.md §3.1–§3.3, §5).
 * <ul>
 * <li>public keys: SEC1 uncompressed, 65 bytes {@code 0x04‖X‖Y}, as {@code b64u} (87 chars), always checked to be a
 * point on the curve;</li>
 * <li>{@code dkid}: {@code b64u(SHA-256(publicKey65)[0..16])} (22 chars);</li>
 * <li>private keys of the backend: unencrypted PKCS#8 PEM ({@code BEGIN PRIVATE KEY}).</li>
 * </ul>
 */
public final class P256 {

	/** Length of a SEC1 uncompressed public key. */
	public static final int PUBLIC_KEY_LENGTH = 65;

	/** Length of the {@code b64u} encoding of a public key. */
	public static final int PUBLIC_KEY_B64U_LENGTH = 87;

	/** Length of a {@code dkid}. */
	public static final int KEY_ID_LENGTH = 22;

	private static final int COORDINATE_LENGTH = 32;
	private static final String PEM_BEGIN = "-----BEGIN PRIVATE KEY-----";
	private static final String PEM_END = "-----END PRIVATE KEY-----";

	/** Curve parameters of secp256r1 from the JDK provider. */
	public static final ECParameterSpec PARAMS = loadParams();

	private P256() {
	}

	/** Order {@code n} of the base point. */
	public static BigInteger order() {
		return PARAMS.getOrder();
	}

	// ---------------------------------------------------------------- public keys

	/**
	 * Parses a {@code b64u} SEC1 uncompressed public key and checks that it is a point on P-256.
	 * @throws CryptoFormatException if the encoding, the length, the prefix or the point is invalid
	 */
	public static ECPublicKey parsePublicKey(String b64u) {
		return parsePublicKey(Base64Url.decode(b64u));
	}

	/**
	 * Parses a SEC1 uncompressed public key (65 bytes) and checks that it is a point on P-256.
	 * @throws CryptoFormatException if the length, the prefix or the point is invalid
	 */
	public static ECPublicKey parsePublicKey(byte[] sec1) {
		if (sec1 == null || sec1.length != PUBLIC_KEY_LENGTH) {
			throw new CryptoFormatException("public key must be " + PUBLIC_KEY_LENGTH + " bytes");
		}
		if (sec1[0] != 0x04) {
			throw new CryptoFormatException("public key must be SEC1 uncompressed (prefix 0x04)");
		}
		BigInteger x = new BigInteger(1, Arrays.copyOfRange(sec1, 1, 1 + COORDINATE_LENGTH));
		BigInteger y = new BigInteger(1, Arrays.copyOfRange(sec1, 1 + COORDINATE_LENGTH, PUBLIC_KEY_LENGTH));
		ECPoint point = new ECPoint(x, y);
		requireOnCurve(point);
		try {
			return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, PARAMS));
		}
		catch (GeneralSecurityException e) {
			throw new CryptoFormatException("public key is not a valid P-256 key", e);
		}
	}

	/** Encodes a public key as SEC1 uncompressed (65 bytes). The key must be a P-256 key. */
	public static byte[] encodePublicKey(ECPublicKey key) {
		requireP256(key.getParams());
		ECPoint w = key.getW();
		requireOnCurve(w);
		byte[] out = new byte[PUBLIC_KEY_LENGTH];
		out[0] = 0x04;
		writeUnsigned(w.getAffineX(), out, 1);
		writeUnsigned(w.getAffineY(), out, 1 + COORDINATE_LENGTH);
		return out;
	}

	/** Encodes a public key as {@code b64u} SEC1 uncompressed (87 chars). */
	public static String encodePublicKeyB64u(ECPublicKey key) {
		return Base64Url.encode(encodePublicKey(key));
	}

	/**
	 * Checks that {@code point} is a finite point on P-256 with both coordinates in {@code [0, p−1]}. The cofactor of
	 * P-256 is 1, so every such point is in the prime-order subgroup.
	 * @throws CryptoFormatException otherwise
	 */
	public static void requireOnCurve(ECPoint point) {
		if (point == null || ECPoint.POINT_INFINITY.equals(point)) {
			throw new CryptoFormatException("public key is the point at infinity");
		}
		EllipticCurve curve = PARAMS.getCurve();
		BigInteger p = ((ECFieldFp) curve.getField()).getP();
		BigInteger x = point.getAffineX();
		BigInteger y = point.getAffineY();
		if (x.signum() < 0 || x.compareTo(p) >= 0 || y.signum() < 0 || y.compareTo(p) >= 0) {
			throw new CryptoFormatException("public key coordinate out of range");
		}
		BigInteger left = y.multiply(y).mod(p);
		BigInteger right = x.pow(3).add(curve.getA().multiply(x)).add(curve.getB()).mod(p);
		if (!left.equals(right)) {
			throw new CryptoFormatException("public key is not a point on P-256");
		}
	}

	// ---------------------------------------------------------------- dkid

	/** {@code dkid = b64u(SHA-256(publicKey65)[0..16])} (§3.1). */
	public static String keyId(ECPublicKey key) {
		return keyId(encodePublicKey(key));
	}

	/** {@code dkid} of a SEC1 uncompressed public key; the key is validated first. */
	public static String keyId(byte[] sec1) {
		parsePublicKey(sec1);
		return Base64Url.encode(Arrays.copyOf(sha256(sec1), 16));
	}

	// ---------------------------------------------------------------- private keys

	/**
	 * Reads an unencrypted PKCS#8 PEM P-256 private key ({@code -----BEGIN PRIVATE KEY-----}). Literal {@code \n}
	 * sequences are accepted as line breaks, so the key can be stored in a single-line environment variable.
	 * @throws IllegalArgumentException if the value is no PKCS#8 PEM P-256 key; the message never contains key
	 *         material
	 */
	public static ECPrivateKey parsePrivateKeyPem(String pem) {
		if (pem == null || pem.isBlank()) {
			throw new IllegalArgumentException("private key is empty");
		}
		String text = pem.replace("\\n", "\n").strip();
		if (text.startsWith("-----BEGIN EC PRIVATE KEY-----")) {
			throw new IllegalArgumentException("private key is SEC1 (BEGIN EC PRIVATE KEY), PKCS#8 is required: "
					+ "convert it with 'openssl pkcs8 -topk8 -nocrypt -in key.pem'");
		}
		if (!text.startsWith(PEM_BEGIN) || !text.endsWith(PEM_END)) {
			throw new IllegalArgumentException("private key must be unencrypted PKCS#8 PEM (BEGIN PRIVATE KEY)");
		}
		String body = text.substring(PEM_BEGIN.length(), text.length() - PEM_END.length()).replaceAll("\\s", "");
		byte[] der;
		try {
			der = Base64.getDecoder().decode(body);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("private key PEM body is not valid base64");
		}
		try {
			ECPrivateKey key = (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
			requireP256(key.getParams());
			BigInteger s = key.getS();
			if (s.signum() <= 0 || s.compareTo(order()) >= 0) {
				throw new IllegalArgumentException("private key scalar out of range");
			}
			return key;
		}
		catch (GeneralSecurityException | ClassCastException e) {
			throw new IllegalArgumentException("private key is not a PKCS#8 EC key");
		}
		finally {
			Arrays.fill(der, (byte) 0);
		}
	}

	/** Computes the public key {@code d·G} of a P-256 private key. */
	public static ECPublicKey publicKeyOf(ECPrivateKey privateKey) {
		requireP256(privateKey.getParams());
		ECNamedCurveParameterSpec spec = ECNamedCurveTable.getParameterSpec("secp256r1");
		org.bouncycastle.math.ec.ECPoint q = spec.getG().multiply(privateKey.getS()).normalize();
		ECPoint point = new ECPoint(q.getAffineXCoord().toBigInteger(), q.getAffineYCoord().toBigInteger());
		requireOnCurve(point);
		try {
			return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, PARAMS));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("cannot build public key", e);
		}
	}

	/** Generates a new random P-256 key pair (CSPRNG). */
	public static KeyPair generateKeyPair() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"));
			return generator.generateKeyPair();
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("P-256 not available", e);
		}
	}

	// ---------------------------------------------------------------- helpers

	/** Throws unless {@code params} describe P-256. */
	static void requireP256(ECParameterSpec params) {
		if (params == null || !PARAMS.getCurve().equals(params.getCurve())
				|| !PARAMS.getGenerator().equals(params.getGenerator()) || !PARAMS.getOrder().equals(params.getOrder())) {
			throw new CryptoFormatException("key is not a P-256 key");
		}
	}

	static byte[] sha256(byte[] data) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(data);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 not available", e);
		}
	}

	/** Writes a non-negative integer as 32 bytes big-endian. */
	static void writeUnsigned(BigInteger value, byte[] out, int offset) {
		if (value.signum() < 0 || value.bitLength() > COORDINATE_LENGTH * 8) {
			throw new IllegalArgumentException("value does not fit into 32 bytes");
		}
		byte[] raw = value.toByteArray();
		int start = raw.length > COORDINATE_LENGTH ? raw.length - COORDINATE_LENGTH : 0;
		int length = raw.length - start;
		System.arraycopy(raw, start, out, offset + COORDINATE_LENGTH - length, length);
	}

	private static ECParameterSpec loadParams() {
		try {
			AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
			parameters.init(new ECGenParameterSpec("secp256r1"));
			return parameters.getParameterSpec(ECParameterSpec.class);
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException("P-256 not available", e);
		}
	}

}
