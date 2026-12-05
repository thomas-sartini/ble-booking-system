package ch.hslu.blebooking.backend.ticket;

/**
 * Receipt upload by any authenticated user as a courier (docs/api/ble-protocol.md §12.3, §13.1).
 */
public interface ReceiptUpload {

	/**
	 * Checks and stores each receipt on its own and signs a terminal update for every terminal with an ACCEPTED or
	 * DUPLICATE receipt.
	 * @throws ch.hslu.blebooking.backend.common.error.ApiException {@code 400 VALIDATION_ERROR} for no or more than
	 *         20 receipts, {@code 429 TOO_MANY_REQUESTS} above 30 requests per minute and user
	 */
	ReceiptUploadResponse upload(long userId, ReceiptUploadRequest request);

}
