package ch.hslu.blebooking.backend.resource;

import java.util.List;

/**
 * Provisioning bundle (docs/api/ble-protocol.md §15.1), shown once to the admin and sent to the terminal with
 * {@code {"cmd":"provision","bundle":{…}}} (§10.9).
 *
 * @param terminalId  {@code tid}
 * @param resourceId  {@code rid}
 * @param backendKeys public keys the terminal trusts for tickets and updates: the current key and, during a
 *                    rotation, the next key (§15.3)
 * @param time        backend time in epoch seconds, sets the terminal clock
 */
public record ProvisioningBundle(long terminalId, long resourceId, List<BackendKey> backendKeys, long time) {

	/**
	 * @param kid       backend key ID
	 * @param publicKey b64u SEC1 uncompressed (87 chars)
	 */
	public record BackendKey(String kid, String publicKey) {
	}

}
