package ch.hslu.blebooking.backend.booking;

/**
 * Body of POST /admin/receipt-conflicts/{id}/resolve (docs/specs/api/rest-api.md): {@code note} 1–500 characters,
 * not blank. Checked by the service.
 */
public record ResolveReceiptConflictRequest(String note) {
}
