package ch.hslu.blebooking.backend.booking;

/**
 * Event type of a terminal receipt, field {@code act} (docs/api/ble-protocol.md §9.6). Stored in receipt.type.
 */
public enum ReceiptType {

	CHECK_IN,
	CHECK_OUT,
	AUTO_END

}
