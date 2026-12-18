package ch.hslu.blebooking.backend.ticket;

/**
 * Source of the {@code ack} value of a terminal update (docs/specs/ble/protocol.md): the highest
 * event number of the terminal that the backend has stored with no gaps, {@code 0} = none.
 */
public interface TerminalAckSource {

	long ackFor(long terminalId);

}
