package ch.hslu.blebooking.backend.device;

import java.util.Optional;

/**
 * Read-only lookup of devices for other modules. Never used by user-facing endpoints of this module.
 */
public interface DeviceDirectory {

	/**
	 * The device if it exists, belongs to {@code userId} and is not revoked; otherwise empty (the ticket endpoint
	 * answers {@code 409 DEVICE_REVOKED} then, §12.2 check 3).
	 */
	Optional<ActiveDevice> findActive(long deviceId, long userId);

}
