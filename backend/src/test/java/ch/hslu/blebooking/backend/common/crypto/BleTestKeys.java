package ch.hslu.blebooking.backend.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Base64;

/**
 * Key helpers for tests.
 * <p>
 * The backend test key is the shared test-vector key ({@code kid tk-test}, docs/api/ble-protocol.md §17,
 * tools/ble-ref/ble-test-vectors.json), the same as in {@code application-test.properties}, so backend tests, the
 * reference tool and the terminal firmware tests use one key. It is public test data and never used outside tests.
 * Other keys (another backend key, device keys) are random per call.
 */
public final class BleTestKeys {

	/** {@code kid} of the shared test key. */
	public static final String TEST_KID = "tk-test";

	/** Private part of the shared test key, PKCS#8 PEM. */
	public static final String TEST_PRIVATE_KEY_PEM = """
			-----BEGIN PRIVATE KEY-----
			MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgHfH8PIK6eyTzby2i
			+Cf3LpwnjozwalICEiT4yfcB5Q6hRANCAAT+gb2nzEwbC++5mMrDezmdyaJHbqdo
			WEkAXgfW0ju/E8EyjOOxYLUytrC6WcHGDAK2X+ghbtfl2DNj3YTJfXil
			-----END PRIVATE KEY-----
			""";

	/** Public part of the shared test key, b64u SEC1 uncompressed (what the terminals get at provisioning). */
	public static final String TEST_PUBLIC_KEY =
			"BP6BvafMTBsL77mYysN7OZ3Jokdup2hYSQBeB9bSO78TwTKM47FgtTK2sLpZwcYMArZf6CFu1-XYM2PdhMl9eKU";

	private BleTestKeys() {
	}

	/** The shared test key ({@code kid tk-test}). */
	public static BleTicketKey testKey() {
		return BleTicketKey.of(TEST_KID, P256.parsePrivateKeyPem(TEST_PRIVATE_KEY_PEM));
	}

	/** Key set with only the shared test key. */
	public static BleTicketKeys testKeys() {
		return new BleTicketKeys(testKey(), null);
	}

	/** JWS service that signs with the shared test key. */
	public static BleJwsService testJws() {
		return new BleJwsService(testKeys());
	}

	/** A new random backend key with the given {@code kid}, e.g. for an unknown or impostor key. */
	public static BleTicketKey randomKey(String kid) {
		return BleTicketKey.of(kid, (ECPrivateKey) P256.generateKeyPair().getPrivate());
	}

	/** Unencrypted PKCS#8 PEM, as {@code openssl pkcs8 -topk8 -nocrypt} writes it. */
	public static String pkcs8Pem(KeyPair pair) {
		String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
			.encodeToString(pair.getPrivate().getEncoded());
		return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
	}

	/** Random P-256 public key as {@code b64u} SEC1, e.g. a device key. */
	public static String randomPublicKeyB64u() {
		return P256.encodePublicKeyB64u((ECPublicKey) P256.generateKeyPair().getPublic());
	}

}
