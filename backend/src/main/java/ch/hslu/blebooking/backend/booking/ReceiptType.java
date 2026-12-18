package ch.hslu.blebooking.backend.booking;

/**
 * Event type of a terminal receipt, field {@code act} (docs/specs/ble/protocol.md). Stored in receipt.type.
 */
public enum ReceiptType {

	CHECK_IN,
	CHECK_OUT,
	AUTO_END

}
