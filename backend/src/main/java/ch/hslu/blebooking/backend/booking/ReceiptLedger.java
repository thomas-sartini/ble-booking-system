package ch.hslu.blebooking.backend.booking;

/**
 * Stores terminal receipts and answers the acknowledgement per terminal (docs/api/ble-protocol.md §13.1 steps 3–5).
 * The caller (the receipt upload in the ticket module) checks terminal, format and signature first.
 */
public interface ReceiptLedger {

	/**
	 * Stores the receipt unless its terminal already has an event with this number, and applies a newly stored receipt
	 * to its booking (§13.2), both in one transaction of their own. Concurrent uploads of the same event store it once;
	 * the others get {@link Outcome#DUPLICATE}, which changes nothing.
	 * @param uploaderId the courier, actor of the RECEIPT_CONFLICT audit entries this upload causes (§13.5)
	 */
	Recorded record(TerminalReceipt receipt, long uploaderId);

	/**
	 * Highest event number of the terminal with all lower numbers stored, {@code 0} = none (§13.1 step 5). An event
	 * missing from the backend is never acknowledged, so the terminal keeps it until it arrives.
	 */
	long contiguousEventNumber(long terminalId);

	/**
	 * @param outcome        what happened to the upload
	 * @param conflictReason for STORED: the booking conflict the receipt was stored with (§13.2), {@code null} = none
	 */
	record Recorded(Outcome outcome, ReceiptConflictReason conflictReason) {

		public Recorded {
			if (conflictReason != null && outcome != Outcome.STORED) {
				throw new IllegalArgumentException("only a stored receipt has a conflict reason");
			}
		}

		public static Recorded stored(ReceiptConflictReason conflictReason) {
			return new Recorded(Outcome.STORED, conflictReason);
		}

		public static Recorded of(Outcome outcome) {
			return new Recorded(outcome, null);
		}

	}

	enum Outcome {

		/** New event, stored and applied to its booking, possibly with a conflict reason. */
		STORED,
		/** The terminal's event with this number is already stored with the same signed content. */
		DUPLICATE,
		/** The terminal's event with this number is already stored with different signed content. */
		CONFLICT,
		/** {@code bid} is not a booking; nothing stored. */
		UNKNOWN_BOOKING

	}

}
