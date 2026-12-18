package ch.hslu.blebooking.backend.resource;

/**
 * Status of a terminal (docs/specs/api/rest-api.md).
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
