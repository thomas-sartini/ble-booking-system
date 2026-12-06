package ch.hslu.blebooking.backend.booking;

import java.util.List;

/**
 * Admin review of receipt conflicts (docs/api/ble-protocol.md §12.4, §13.2). Only for admins; the controller enforces
 * the role. Errors are thrown as {@link ch.hslu.blebooking.backend.common.error.ApiException}.
 */
public interface ReceiptConflictAdministration {

	/** Maximum length of a resolution note. */
	int MAX_NOTE_LENGTH = 500;

	/**
	 * Receipts with a conflict reason that are not resolved yet, oldest first. {@code VALIDATION_ERROR} unless
	 * {@code status} is {@code OPEN}, the only status the contract defines.
	 */
	List<ReceiptConflictDto> list(String status);

	/**
	 * Marks the conflict of a receipt as resolved and audits the note as RECEIPT_CONFLICT_RESOLVED (§13.5).
	 * Idempotent: an already resolved conflict is returned unchanged and not audited again. Errors in this order:
	 * {@code VALIDATION_ERROR} (note missing, blank or longer than {@value #MAX_NOTE_LENGTH} characters),
	 * {@code NOT_FOUND} (unknown receipt, or a receipt without conflict).
	 * @param adminUserId the admin, for the audit log
	 * @param receiptId   the receipt id as given in the path; a malformed id is unknown
	 */
	ReceiptConflictDto resolve(long adminUserId, String receiptId, ResolveReceiptConflictRequest request);

}
