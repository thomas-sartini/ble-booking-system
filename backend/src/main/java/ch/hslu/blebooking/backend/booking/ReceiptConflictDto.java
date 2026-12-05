package ch.hslu.blebooking.backend.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * A receipt conflict in the admin API (docs/api/ble-protocol.md §12.4, §13.2): a stored receipt with a conflict
 * reason.
 *
 * @param receiptId  id of the stored receipt, used by POST /admin/receipt-conflicts/{id}/resolve
 * @param tid        terminal
 * @param en         event number of the terminal
 * @param act        CHECK_IN, CHECK_OUT or AUTO_END
 * @param bid        booking of the receipt
 * @param reason     why the receipt did not fit its booking
 * @param receivedAt when the backend stored the receipt
 * @param resolvedAt when an admin marked it resolved, {@code null} while open
 */
public record ReceiptConflictDto(UUID receiptId, long tid, long en, ReceiptType act, long bid,
		ReceiptConflictReason reason, Instant receivedAt, Instant resolvedAt) {
}
