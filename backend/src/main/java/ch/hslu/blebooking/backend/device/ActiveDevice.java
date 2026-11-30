package ch.hslu.blebooking.backend.device;

/**
 * An active (not revoked) device of a user, for other modules (e.g. the ticket endpoint, §12.2).
 *
 * @param id        device id
 * @param publicKey device public key as b64u SEC1 uncompressed (87 chars), validated at registration; the ticket
 *                  claim {@code dpk}
 * @param keyId     {@code dkid}
 */
public record ActiveDevice(long id, String publicKey, String keyId) {
}
