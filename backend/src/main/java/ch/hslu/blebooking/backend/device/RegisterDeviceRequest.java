package ch.hslu.blebooking.backend.device;

/**
 * Body of POST /devices (docs/api/ble-protocol.md §12.1). Checked by the service: {@code name} 1–64 chars,
 * {@code publicKey} a valid P-256 point as b64u SEC1 uncompressed (87 chars).
 */
public record RegisterDeviceRequest(String name, String publicKey) {
}
