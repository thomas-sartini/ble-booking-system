package ch.hslu.blebooking.backend.booking;

/**
 * Stores terminal receipts and answers the acknowledgement per terminal (docs/api/ble-protocol.md §13.1 steps 3–5).
 * The caller (the receipt upload in the ticket module) checks terminal, format and signature first.
 */
public interface ReceiptLedger {

	/**
	 * Stores the receipt in its own transaction unless its terminal already has an event with this number.
	 * Concurrent uploads of the same event store it once; the others get {@link Outcome#DUPLICATE}.
	 */
	Outcome record(TerminalReceipt receipt);

	/**
	 * Highest event number of the terminal with all lower numbers stored, {@code 0} = none (§13.1 step 5). An event
	 * missing from the backend is never acknowledged, so the terminal keeps it until it arrives.
	 */
	long contiguousEventNumber(long terminalId);

	enum Outcome {

		/** New event, stored. */
		STORED,
		/** The terminal's event with this number is already stored with the same signed content. */
		DUPLICATE,
		/** The terminal's event with this number is already stored with different signed content. */
		CONFLICT,
		/** {@code bid} is not a booking; nothing stored. */
		UNKNOWN_BOOKING

	}

}
