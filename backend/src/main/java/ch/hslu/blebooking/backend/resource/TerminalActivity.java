package ch.hslu.blebooking.backend.resource;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * Receipt activity of terminals for the admin list (docs/api/ble-protocol.md §12.4). Receipts belong to the booking
 * module, which implements this; it is declared here so that resource does not depend on booking.
 */
public interface TerminalActivity {

	/** Activity of the given terminals; a terminal without stored receipts is missing from the result. */
	List<Activity> forTerminals(Collection<Long> terminalIds);

	/**
	 * @param terminalId      {@code tid}
	 * @param lastEventNumber highest stored event number
	 * @param lastReceiptAt   time the last receipt was stored
	 */
	record Activity(Long terminalId, Long lastEventNumber, Instant lastReceiptAt) {
	}

}
