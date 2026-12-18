package ch.hslu.blebooking.backend.resource;

/**
 * A registered terminal in any status, for other modules (e.g. the receipt upload,
 * docs/specs/ble/recovery-and-sync.md).
 *
 * @param id         {@code tid}
 * @param resourceId {@code rid}
 * @param publicKey  terminal identity public key, b64u SEC1 uncompressed (87 chars). Validated at registration;
 *                   terminals from before V7 are REMOVED and may have an invalid key
 * @param status     ACTIVE, INACTIVE or REMOVED
 */
public record RegisteredTerminal(long id, long resourceId, String publicKey, TerminalStatus status) {
}
