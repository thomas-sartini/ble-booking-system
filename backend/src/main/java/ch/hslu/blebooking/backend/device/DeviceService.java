package ch.hslu.blebooking.backend.device;

import java.util.List;

/**
 * Registration, listing and revocation of the caller's devices (docs/api/ble-protocol.md §12.1).
 * Errors are thrown as {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 */
public interface DeviceService {

	/** Most active devices per user; registering one more revokes the oldest active one (§19 D-S11). */
	int MAX_ACTIVE_DEVICES = 3;

	/**
	 * Registers the caller's device key.
	 * <ul>
	 * <li>{@code VALIDATION_ERROR} if the name is not 1–64 chars or the key is not a valid P-256 point;</li>
	 * <li>{@code DEVICE_EXISTS} if the key belongs to another user (also if that device is revoked);</li>
	 * <li>if the caller registered the key already, the existing device is returned unchanged ({@code created =
	 * false}); a revoked device stays revoked;</li>
	 * <li>otherwise the device is created and, if the caller then has more than {@value #MAX_ACTIVE_DEVICES} active
	 * devices, the oldest active ones are revoked.</li>
	 * </ul>
	 */
	RegisteredDevice register(long userId, RegisterDeviceRequest request);

	/** The caller's devices, newest first, revoked ones included. */
	List<DeviceDto> list(long userId);

	/**
	 * Revokes one of the caller's devices. Idempotent: an already revoked device keeps its revocation time.
	 * {@code NOT_FOUND} if the device is unknown or belongs to another user.
	 */
	void revoke(long deviceId, long userId);

}
