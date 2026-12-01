package ch.hslu.blebooking.backend.common.crypto;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The configured backend ticket signing keys (docs/api/ble-protocol.md §5, §15.3).
 * <p>
 * The <b>current</b> key signs every ticket and terminal update. The optional <b>next</b> key exists only during a
 * key rotation: it is given to the terminals together with the current key, so the keys can be swapped later. Both
 * keys are known for verification.
 */
public final class BleTicketKeys {

	/** {@code kid} of the random key that the dev profile uses when no key is configured. */
	public static final String DEV_EPHEMERAL_KID = "dev-ephemeral";

	private static final Logger log = LoggerFactory.getLogger(BleTicketKeys.class);

	private final BleTicketKey current;
	private final BleTicketKey next;

	public BleTicketKeys(BleTicketKey current, BleTicketKey next) {
		if (current == null) {
			throw new IllegalArgumentException("current key is required");
		}
		if (next != null) {
			if (next.kid().equals(current.kid())) {
				throw new IllegalArgumentException("next kid must differ from the current kid");
			}
			if (next.publicKey().getW().equals(current.publicKey().getW())) {
				throw new IllegalArgumentException("next key must differ from the current key");
			}
		}
		this.current = current;
		this.next = next;
	}

	/**
	 * Loads the keys from the configuration.
	 * <ul>
	 * <li>{@code BLE_TICKET_PRIVATE_KEY} and {@code BLE_TICKET_KID} are required. Without a private key the
	 * application does not start, except in the dev profile: there a random key is generated at every start and a
	 * warning is logged (tickets of an earlier start become invalid).</li>
	 * <li>{@code BLE_TICKET_NEXT_PRIVATE_KEY} and {@code BLE_TICKET_NEXT_KID} are optional, but only together.</li>
	 * </ul>
	 * Error messages name the variable, never key material.
	 * @throws IllegalStateException if the configuration is missing or invalid
	 */
	public static BleTicketKeys load(BleTicketKeyProperties properties, boolean devProfile) {
		BleTicketKey current;
		if (isBlank(properties.privateKey())) {
			if (!devProfile) {
				throw new IllegalStateException(
						"BLE_TICKET_PRIVATE_KEY is not set: the backend cannot sign BLE tickets "
								+ "(see docs/api/ble-protocol.md §5 and .env.example)");
			}
			String kid = isBlank(properties.kid()) ? DEV_EPHEMERAL_KID : properties.kid().strip();
			current = build(kid, P256.generateKeyPair(), "BLE_TICKET_KID");
			log.warn("BLE_TICKET_PRIVATE_KEY is not set: using a random BLE ticket key (kid={}) for this run only. "
					+ "Tickets and terminal updates become invalid after a restart. Never use this outside dev.", kid);
		}
		else {
			current = parse(properties.privateKey(), properties.kid(), "BLE_TICKET_PRIVATE_KEY", "BLE_TICKET_KID");
		}

		BleTicketKey next = null;
		boolean nextKeySet = !isBlank(properties.nextPrivateKey());
		boolean nextKidSet = !isBlank(properties.nextKid());
		if (nextKeySet != nextKidSet) {
			throw new IllegalStateException(
					"BLE_TICKET_NEXT_PRIVATE_KEY and BLE_TICKET_NEXT_KID must be set together or not at all");
		}
		if (nextKeySet) {
			next = parse(properties.nextPrivateKey(), properties.nextKid(), "BLE_TICKET_NEXT_PRIVATE_KEY",
					"BLE_TICKET_NEXT_KID");
		}

		try {
			return new BleTicketKeys(current, next);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException("BLE_TICKET_NEXT_*: " + e.getMessage());
		}
	}

	/** Key that signs new tickets and terminal updates. */
	public BleTicketKey current() {
		return current;
	}

	/** Next key during a rotation. */
	public Optional<BleTicketKey> next() {
		return Optional.ofNullable(next);
	}

	/** Known key with this {@code kid} (current or next). */
	public Optional<BleTicketKey> find(String kid) {
		if (current.kid().equals(kid)) {
			return Optional.of(current);
		}
		if (next != null && next.kid().equals(kid)) {
			return Optional.of(next);
		}
		return Optional.empty();
	}

	/** All known keys, current first. This is the {@code backendKeys} list of the provisioning bundle (§15.1). */
	public List<BleTicketKey> all() {
		List<BleTicketKey> keys = new ArrayList<>(2);
		keys.add(current);
		if (next != null) {
			keys.add(next);
		}
		return List.copyOf(keys);
	}

	@Override
	public String toString() {
		return "BleTicketKeys[current=" + current.kid() + ", next=" + (next == null ? "-" : next.kid()) + "]";
	}

	private static BleTicketKey parse(String pem, String kid, String keyVariable, String kidVariable) {
		if (isBlank(kid)) {
			throw new IllegalStateException(kidVariable + " is not set");
		}
		ECPrivateKey privateKey;
		try {
			privateKey = P256.parsePrivateKeyPem(pem);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException(keyVariable + " is invalid: " + e.getMessage());
		}
		try {
			return BleTicketKey.of(kid.strip(), privateKey);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException(kidVariable + " is invalid: " + e.getMessage());
		}
	}

	private static BleTicketKey build(String kid, KeyPair pair, String kidVariable) {
		try {
			return new BleTicketKey(kid, (ECPrivateKey) pair.getPrivate(),
					(ECPublicKey) pair.getPublic());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalStateException(kidVariable + " is invalid: " + e.getMessage());
		}
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

}
