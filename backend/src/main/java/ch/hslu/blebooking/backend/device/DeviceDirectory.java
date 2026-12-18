package ch.hslu.blebooking.backend.device;

import java.util.Optional;

/**
 * Read-only lookup of devices for other modules. Never used by user-facing endpoints of this module.
 */
public interface DeviceDirectory {

	/**
	 * The device if it exists, belongs to {@code userId} and is not revoked; otherwise empty (the ticket endpoint
	 * answers {@code 409 DEVICE_REVOKED} then).
	 */
	Optional<ActiveDevice> findActive(long deviceId, long userId);

	/**
	 * Whether {@code keyId} ({@code dkid}) is the key of a device of {@code userId}, revoked or not. A revoked device
	 * may still end its loan, so its receipts are the owner's (docs/specs/ble/recovery-and-sync.md WRONG_DEVICE).
	 */
	boolean isKeyOfUser(String keyId, long userId);

}
