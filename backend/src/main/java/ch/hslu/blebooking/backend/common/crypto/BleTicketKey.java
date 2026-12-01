package ch.hslu.blebooking.backend.common.crypto;

import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.regex.Pattern;

/**
 * One backend ticket signing key (docs/api/ble-protocol.md §5): a P-256 key pair and its {@code kid}.
 *
 * @param kid        key ID {@code [a-z0-9-]{1,32}}, written into the JWS header
 * @param privateKey signs tickets and terminal updates; never logged, never leaves the backend
 * @param publicKey  given to the terminals at provisioning
 */
public record BleTicketKey(String kid, ECPrivateKey privateKey, ECPublicKey publicKey) {

	/** Allowed format of a backend key ID (§3.1). */
	public static final Pattern KID_PATTERN = Pattern.compile("[a-z0-9-]{1,32}");

	public BleTicketKey {
		if (kid == null || !KID_PATTERN.matcher(kid).matches()) {
			throw new IllegalArgumentException("kid must match [a-z0-9-]{1,32}");
		}
		P256.requireP256(privateKey.getParams());
		P256.requireP256(publicKey.getParams());
		if (!P256.publicKeyOf(privateKey).getW().equals(publicKey.getW())) {
			throw new IllegalArgumentException("public key does not belong to the private key");
		}
	}

	/** Builds the key from its private part; the public key is derived. */
	public static BleTicketKey of(String kid, ECPrivateKey privateKey) {
		return new BleTicketKey(kid, privateKey, P256.publicKeyOf(privateKey));
	}

	/** Public key as {@code b64u} SEC1 uncompressed (87 chars), as in the provisioning bundle (§15.1). */
	public String publicKeyB64u() {
		return P256.encodePublicKeyB64u(publicKey);
	}

	/** Never prints key material. */
	@Override
	public String toString() {
		return "BleTicketKey[kid=" + kid + "]";
	}

}
