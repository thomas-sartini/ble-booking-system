package ch.hslu.blebooking.backend.resource;

/**
 * Status of a terminal (docs/api/ble-protocol.md §12.4, §15.2).
 * <ul>
 * <li>{@code ACTIVE}: tickets are issued, receipts accepted;</li>
 * <li>{@code INACTIVE}: maintenance, no new tickets, receipts still accepted;</li>
 * <li>{@code REMOVED}: lost or compromised, no tickets, receipts rejected. Final; a replacement is registered as a
 * new terminal.</li>
 * </ul>
 */
public enum TerminalStatus {

	ACTIVE,
	INACTIVE,
	REMOVED

}
