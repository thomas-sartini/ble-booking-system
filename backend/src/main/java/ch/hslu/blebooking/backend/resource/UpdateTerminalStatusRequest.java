package ch.hslu.blebooking.backend.resource;

/**
 * Body of PATCH /admin/terminals/{id}: {@code status} is {@code ACTIVE}, {@code INACTIVE} or {@code REMOVED}.
 * Checked by the service.
 */
public record UpdateTerminalStatusRequest(String status) {
}
