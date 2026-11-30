package ch.hslu.blebooking.backend.common.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Backend ticket signing keys from the environment (docs/api/ble-protocol.md §5, §15.3).
 *
 * @param privateKey     {@code BLE_TICKET_PRIVATE_KEY}: current key, unencrypted PKCS#8 PEM
 * @param kid            {@code BLE_TICKET_KID}: ID of the current key
 * @param nextPrivateKey {@code BLE_TICKET_NEXT_PRIVATE_KEY}: next key during a rotation, optional
 * @param nextKid        {@code BLE_TICKET_NEXT_KID}: ID of the next key, optional
 */
@ConfigurationProperties("app.ble.ticket")
public record BleTicketKeyProperties(String privateKey, String kid, String nextPrivateKey, String nextKid) {

	/** Never prints key material. */
	@Override
	public String toString() {
		return "BleTicketKeyProperties[kid=" + kid + ", nextKid=" + nextKid + "]";
	}

}
