package ch.hslu.blebooking.backend.ticket;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;

import org.springframework.stereotype.Service;

import com.nimbusds.jwt.JWTClaimsSet;

import ch.hslu.blebooking.backend.common.crypto.BleJwsService;

/**
 * Signs terminal updates ({@code typ bk-update+jwt}, docs/api/ble-protocol.md §6.2): the backend acknowledgement and
 * the trusted time for one terminal. Used by the ticket endpoint (§12.2) and the receipt upload (§12.3).
 */
@Service
public class TerminalUpdateSigningService {

	/** {@code typ} header of a terminal update. */
	public static final String TYP = "bk-update+jwt";

	/** Longest terminal update JWS (§3.4). */
	static final int MAX_LENGTH = 512;

	private final BleJwsService jws;
	private final Clock clock;

	public TerminalUpdateSigningService(BleJwsService jws, Clock clock) {
		this.jws = jws;
		this.clock = clock;
	}

	/**
	 * Signs an update for one terminal with {@code iat = now}.
	 * @param terminalId {@code tid}, the target terminal
	 * @param ack        highest event number of this terminal stored with no gaps, {@code 0} = none
	 * @throws IllegalArgumentException if {@code terminalId} is not positive or {@code ack} is negative
	 */
	public SignedTerminalUpdate sign(long terminalId, long ack) {
		return sign(terminalId, ack, clock.instant());
	}

	/** Same as {@link #sign(long, long)} with a given issue time ({@code iat = floor(now)}). */
	public SignedTerminalUpdate sign(long terminalId, long ack, Instant now) {
		if (terminalId <= 0) {
			throw new IllegalArgumentException("terminalId must be positive");
		}
		if (ack < 0) {
			throw new IllegalArgumentException("ack must not be negative");
		}
		Instant iat = Instant.ofEpochSecond(now.getEpochSecond());
		JWTClaimsSet claims = new JWTClaimsSet.Builder()
			.claim("tid", terminalId)
			.issueTime(Date.from(iat))
			.claim("ack", ack)
			.build();
		String token = jws.sign(TYP, claims);
		if (token.length() > MAX_LENGTH) {
			throw new IllegalStateException("terminal update JWS longer than " + MAX_LENGTH + " chars");
		}
		return new SignedTerminalUpdate(token, terminalId, iat, ack);
	}

	/**
	 * A signed terminal update.
	 *
	 * @param jws        the update, JWS compact serialization
	 * @param terminalId {@code tid}
	 * @param issuedAt   {@code iat}, the trusted time
	 * @param ack        {@code ack}
	 */
	public record SignedTerminalUpdate(String jws, long terminalId, Instant issuedAt, long ack) {
	}

}
