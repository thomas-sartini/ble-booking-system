package ch.hslu.blebooking.backend.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.util.Base64;

/**
 * Key helpers for unit tests. Every call creates a new random key, so no key material lives in test code.
 */
public final class BleTestKeys {

	private BleTestKeys() {
	}

	public static BleTicketKey randomKey(String kid) {
		return BleTicketKey.of(kid, (ECPrivateKey) P256.generateKeyPair().getPrivate());
	}

	public static BleTicketKeys keys(String kid) {
		return new BleTicketKeys(randomKey(kid), null);
	}

	public static BleJwsService jws(String kid) {
		return new BleJwsService(keys(kid));
	}

	/** Unencrypted PKCS#8 PEM, as {@code openssl pkcs8 -topk8 -nocrypt} writes it. */
	public static String pkcs8Pem(KeyPair pair) {
		String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
			.encodeToString(pair.getPrivate().getEncoded());
		return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
	}

	/** Random P-256 public key as {@code b64u} SEC1. */
	public static String randomPublicKeyB64u() {
		return P256.encodePublicKeyB64u((java.security.interfaces.ECPublicKey) P256.generateKeyPair().getPublic());
	}

}
