package ch.hslu.blebooking.backend.booking;

/**
 * Body of POST /admin/receipt-conflicts/{id}/resolve (docs/api/ble-protocol.md §12.4): {@code note} 1–500 characters,
 * not blank. Checked by the service.
 */
public record ResolveReceiptConflictRequest(String note) {
}
