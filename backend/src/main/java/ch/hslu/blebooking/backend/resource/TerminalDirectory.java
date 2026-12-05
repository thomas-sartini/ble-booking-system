package ch.hslu.blebooking.backend.resource;

import java.util.Optional;

/**
 * Read-only lookup of terminals for other modules.
 */
public interface TerminalDirectory {

	/**
	 * The ACTIVE terminal of the resource, or empty if it has none (INACTIVE, REMOVED or never registered); the
	 * ticket endpoint answers {@code 409 NO_TERMINAL} then (§12.2 check 6).
	 */
	Optional<ActiveTerminal> findActiveByResource(long resourceId);

	/** The terminal with this {@code tid} in any status, or empty if it was never registered. */
	Optional<RegisteredTerminal> findById(long terminalId);

}
