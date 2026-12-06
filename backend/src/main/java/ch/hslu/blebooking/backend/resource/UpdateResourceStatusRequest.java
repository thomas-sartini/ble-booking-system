package ch.hslu.blebooking.backend.resource;

/**
 * Body of PATCH /admin/resources/{id}/status.
 *
 * @param status {@code ACTIVE} or {@code INACTIVE}
 */
public record UpdateResourceStatusRequest(String status) {
}
