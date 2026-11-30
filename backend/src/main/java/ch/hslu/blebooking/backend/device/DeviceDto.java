package ch.hslu.blebooking.backend.device;

import java.time.Instant;

/**
 * A device as returned by the API (docs/api/ble-protocol.md §12.1). The public key itself is not returned.
 *
 * @param id        device id, sent by the app when it requests a ticket
 * @param keyId     {@code dkid} of the device key
 * @param name      name given by the app, e.g. the device model
 * @param createdAt registration time
 * @param revokedAt revocation time, {@code null} while the device is active
 */
public record DeviceDto(long id, String keyId, String name, Instant createdAt, Instant revokedAt) {
}
