package ch.hslu.blebooking.backend.resource;

import java.time.Instant;

/**
 * A terminal in the admin API (docs/api/ble-protocol.md §12.4).
 *
 * @param id                   {@code tid}
 * @param resourceId           resource of the terminal
 * @param resourceName         its name
 * @param status               current status
 * @param publicKeyFingerprint {@code b64u(SHA-256(publicKey65)[0..16])}, 22 chars, computed like a {@code dkid};
 *                             compare with the key shown by the terminal
 * @param lastEventNumber      highest stored event number, {@code null} until receipts are processed
 * @param lastReceiptAt        time of the last stored receipt, {@code null} until receipts are processed
 * @param createdAt            registration time
 */
public record TerminalDto(long id, long resourceId, String resourceName, TerminalStatus status,
		String publicKeyFingerprint, Long lastEventNumber, Instant lastReceiptAt, Instant createdAt) {
}
