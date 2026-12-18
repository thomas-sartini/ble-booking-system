package ch.hslu.blebooking.backend.resource;

/**
 * Body of POST /admin/terminals (docs/specs/api/rest-api.md). Checked by the service: {@code resourceId}
 * required, {@code publicKey} a valid P-256 point as b64u SEC1 uncompressed (from the terminal's {@code keygen}).
 */
public record RegisterTerminalRequest(Long resourceId, String publicKey) {
}
