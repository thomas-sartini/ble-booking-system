package ch.hslu.blebooking.backend.resource;

/**
 * The ACTIVE terminal of a resource, for other modules (e.g. the ticket endpoint, §12.2).
 *
 * @param id         {@code tid}
 * @param resourceId {@code rid}
 * @param publicKey  terminal identity public key, b64u SEC1 uncompressed (87 chars), validated at registration
 */
public record ActiveTerminal(long id, long resourceId, String publicKey) {
}
