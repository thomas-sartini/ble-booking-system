package ch.hslu.blebooking.backend.device.internal;

import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;

import ch.hslu.blebooking.backend.common.crypto.CryptoFormatException;
import ch.hslu.blebooking.backend.common.crypto.P256;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.device.ActiveDevice;
import ch.hslu.blebooking.backend.device.DeviceDirectory;
import ch.hslu.blebooking.backend.device.DeviceDto;
import ch.hslu.blebooking.backend.device.DeviceService;
import ch.hslu.blebooking.backend.device.RegisterDeviceRequest;
import ch.hslu.blebooking.backend.device.RegisteredDevice;

/**
 * Device registration, listing and revocation (docs/api/ble-protocol.md §12.1) and the device lookup for other
 * modules.
 * <p>
 * The key ID is unique over all users (V6). A registration inserts with {@code ON CONFLICT (key_id) DO NOTHING}, so
 * two concurrent registrations of the same key never fail with a constraint violation: the second one finds the
 * first one's row and answers {@code 200} or {@code 409}. The user's active devices are locked first, so concurrent
 * registrations of one user run one after the other and the limit of {@value DeviceService#MAX_ACTIVE_DEVICES}
 * active devices holds.
 */
@Service
class DeviceServiceImpl implements DeviceService, DeviceDirectory {

	private static final Logger log = LoggerFactory.getLogger(DeviceServiceImpl.class);

	static final int MAX_NAME_LENGTH = 64;

	private final DeviceRepository devices;
	private final AuditTrail audit;

	DeviceServiceImpl(DeviceRepository devices, AuditTrail audit) {
		this.devices = devices;
		this.audit = audit;
	}

	@Override
	@Transactional
	public RegisteredDevice register(long userId, RegisterDeviceRequest request) {
		if (request == null) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "Request body is missing.");
		}
		String name = validName(request.name());
		ECPublicKey key = validPublicKey(request.publicKey());
		String publicKey = P256.encodePublicKeyB64u(key);
		String keyId = P256.keyId(key);

		devices.lockActiveByUserId(userId);

		Optional<Device> existing = devices.findByKeyId(keyId);
		if (existing.isPresent()) {
			return alreadyRegistered(existing.get(), userId);
		}

		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		if (devices.insertIfAbsent(userId, name, publicKey, keyId, now) == 0) {
			// registered concurrently between the lookup and the insert
			return alreadyRegistered(devices.findByKeyId(keyId).orElseThrow(), userId);
		}
		Device device = devices.findByKeyId(keyId).orElseThrow();

		List<Device> active = devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAscIdAsc(userId);
		for (int i = 0; i < active.size() - MAX_ACTIVE_DEVICES; i++) {
			Device oldest = active.get(i);
			oldest.revoke(now);
			log.info("Device {} of user {} revoked: more than {} active devices", oldest.getId(), userId,
					MAX_ACTIVE_DEVICES);
			audited(userId, "DEVICE_REVOKED", oldest);
		}
		log.info("Device {} registered for user {}", device.getId(), userId);
		audited(userId, "DEVICE_REGISTERED", device);
		return new RegisteredDevice(toDto(device), true);
	}

	@Override
	@Transactional(readOnly = true)
	public List<DeviceDto> list(long userId) {
		return devices.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream().map(DeviceServiceImpl::toDto).toList();
	}

	@Override
	@Transactional
	public void revoke(long deviceId, long userId) {
		Device device = devices.findByIdAndUserId(deviceId, userId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Device not found."));
		if (device.isActive()) {
			device.revoke(Instant.now().truncatedTo(ChronoUnit.MICROS));
			log.info("Device {} of user {} revoked by the user", deviceId, userId);
			audited(userId, "DEVICE_REVOKED", device);
		}
	}

	/** Audit log entry (docs/api/ble-protocol.md §13.5): deviceId and keyId, never the public key. */
	private void audited(long userId, String action, Device device) {
		audit.record(new AuditEntry(userId, action, "DEVICE", device.getId(), AuditOutcome.SUCCESS,
				Map.of("deviceId", device.getId(), "keyId", device.getKeyId())));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<ActiveDevice> findActive(long deviceId, long userId) {
		return devices.findByIdAndUserId(deviceId, userId)
			.filter(Device::isActive)
			.map(d -> new ActiveDevice(d.getId(), d.getPublicKey(), d.getKeyId()));
	}

	@Override
	@Transactional(readOnly = true)
	public boolean isKeyOfUser(String keyId, long userId) {
		return devices.existsByKeyIdAndUserId(keyId, userId);
	}

	private static RegisteredDevice alreadyRegistered(Device device, long userId) {
		if (device.getUserId() != userId) {
			throw new ApiException(ErrorCode.DEVICE_EXISTS, "This device key is registered by another user.");
		}
		return new RegisteredDevice(toDto(device), false);
	}

	private static String validName(String name) {
		String stripped = name == null ? "" : name.strip();
		int length = stripped.codePointCount(0, stripped.length());
		if (length < 1 || length > MAX_NAME_LENGTH) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"name must be between 1 and " + MAX_NAME_LENGTH + " characters.");
		}
		return stripped;
	}

	/** Parses and validates the key: strict b64u, 65 bytes SEC1 uncompressed, point on P-256. */
	private static ECPublicKey validPublicKey(String publicKey) {
		try {
			return P256.parsePublicKey(publicKey);
		}
		catch (CryptoFormatException e) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"publicKey must be a P-256 public key, SEC1 uncompressed, base64url without padding.");
		}
	}

	private static DeviceDto toDto(Device device) {
		return new DeviceDto(device.getId(), device.getKeyId(), device.getName(), device.getCreatedAt(),
				device.getRevokedAt());
	}

}
