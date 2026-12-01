package ch.hslu.blebooking.backend.resource;

/**
 * Body of POST /admin/terminals (docs/api/ble-protocol.md §12.4). Checked by the service: {@code resourceId}
 * required, {@code publicKey} a valid P-256 point as b64u SEC1 uncompressed (from the terminal's {@code keygen},
 * §10.9).
 */
public record RegisterTerminalRequest(Long resourceId, String publicKey) {
}
