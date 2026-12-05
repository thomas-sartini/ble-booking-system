package ch.hslu.blebooking.backend.ticket;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Response of {@code POST /terminal-receipts} (docs/api/ble-protocol.md §12.3).
 *
 * @param results         one per uploaded receipt, in upload order
 * @param terminalUpdates one fresh signed terminal update per terminal with at least one ACCEPTED or DUPLICATE receipt
 */
public record ReceiptUploadResponse(List<Result> results, List<String> terminalUpdates) {

	/**
	 * @param tid    {@code tid} of the receipt, {@code null} if it has none that is valid
	 * @param en     {@code en} of the receipt, {@code null} if it has none that is valid
	 * @param status result
	 * @param reason set only for REJECTED
	 */
	public record Result(Long tid, Long en, ReceiptStatus status,
			@JsonInclude(JsonInclude.Include.NON_NULL) ReceiptRejectReason reason) {
	}

}
