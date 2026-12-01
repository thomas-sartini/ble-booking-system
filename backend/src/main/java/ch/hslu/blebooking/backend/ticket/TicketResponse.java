package ch.hslu.blebooking.backend.ticket;

import java.time.Instant;

/**
 * Response of POST /bookings/{id}/tickets (docs/api/ble-protocol.md §12.2).
 *
 * @param ticket         check-in ticket, JWS {@code bk-ticket+jwt}
 * @param expiresAt      the ticket's {@code exp}
 * @param terminal       the terminal of the booked resource; the app verifies its handshake with this key and caches
 *                       it for the check-out
 * @param terminalUpdate terminal update, JWS {@code bk-update+jwt}, for this terminal
 */
public record TicketResponse(String ticket, Instant expiresAt, Terminal terminal, String terminalUpdate) {

	/**
	 * @param id         {@code tid}
	 * @param resourceId {@code rid}
	 * @param publicKey  terminal identity public key, b64u SEC1 uncompressed
	 */
	public record Terminal(long id, long resourceId, String publicKey) {
	}

	/** Never prints the ticket or the update. */
	@Override
	public String toString() {
		return "TicketResponse[expiresAt=" + expiresAt + ", terminal=" + terminal.id() + "]";
	}

}
