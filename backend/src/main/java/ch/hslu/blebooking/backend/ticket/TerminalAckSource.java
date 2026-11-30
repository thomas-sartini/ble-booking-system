package ch.hslu.blebooking.backend.ticket;

/**
 * Source of the {@code ack} value of a terminal update (docs/api/ble-protocol.md §6.2, §13.1 step 5): the highest
 * event number of the terminal that the backend has stored with no gaps, {@code 0} = none.
 * <p>
 * Until receipts are stored (#179) the only implementation answers {@code 0}; #179 replaces it with one that reads the
 * stored receipts.
 */
public interface TerminalAckSource {

	long ackFor(long terminalId);

}
