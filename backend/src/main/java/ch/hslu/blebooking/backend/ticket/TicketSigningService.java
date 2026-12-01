package ch.hslu.blebooking.backend.ticket;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.nimbusds.jwt.JWTClaimsSet;

import ch.hslu.blebooking.backend.common.crypto.BleJwsService;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * Signs check-in tickets ({@code typ bk-ticket+jwt}, docs/api/ble-protocol.md §6.1). It does not check whether the
 * caller may get a ticket; that is the job of the ticket endpoint (§12.2). Tickets are not stored (§6.1).
 */
@Service
public class TicketSigningService {

	/** {@code typ} header of a check-in ticket. */
	public static final String TYP = "bk-ticket+jwt";

	/** Only ticket action in v1. */
	public static final String ACT_CHECK_IN = "CHECK_IN";

	/** Longest ticket lifetime: 30 min (§19 D-S2). */
	static final long MAX_LIFETIME_SECONDS = 1800;

	/** The check-in window ends 10 min before the booking end (§19 D-S3). */
	static final long END_MARGIN_SECONDS = 600;

	/** Longest ticket JWS (§3.4). */
	static final int MAX_LENGTH = 1024;

	private final BleJwsService jws;
	private final Clock clock;

	public TicketSigningService(BleJwsService jws, Clock clock) {
		this.jws = jws;
		this.clock = clock;
	}

	/**
	 * Signs a new ticket with a new {@code jti}. {@code iat = nbf = now},
	 * {@code exp = min(iat + 1800, bend − 600)}.
	 * @param bookingId          {@code bid}
	 * @param resourceId         {@code rid}
	 * @param terminalId         {@code tid}, the terminal of that resource
	 * @param devicePublicKey    {@code dpk}: the device public key as {@code b64u} SEC1 (validated as a P-256 point)
	 * @param bookingEnd         {@code bend}: end of the booking
	 * @throws IllegalArgumentException if an ID is not positive, the key is invalid or the check-in window has already
	 *         ended ({@code exp < iat})
	 */
	public SignedTicket sign(long bookingId, long resourceId, long terminalId, String devicePublicKey,
			Instant bookingEnd) {
		return sign(bookingId, resourceId, terminalId, devicePublicKey, bookingEnd, clock.instant());
	}

	/**
	 * Same as {@link #sign(long, long, long, String, Instant)} with a given issue time, so a caller that has checked
	 * the check-in window at {@code now} signs with exactly that time ({@code iat = floor(now)}).
	 */
	public SignedTicket sign(long bookingId, long resourceId, long terminalId, String devicePublicKey,
			Instant bookingEnd, Instant now) {
		requirePositive(bookingId, "bookingId");
		requirePositive(resourceId, "resourceId");
		requirePositive(terminalId, "terminalId");
		String dpk = P256.encodePublicKeyB64u(P256.parsePublicKey(devicePublicKey));

		long iat = now.getEpochSecond();
		long bend = bookingEnd.getEpochSecond();
		long exp = Math.min(iat + MAX_LIFETIME_SECONDS, bend - END_MARGIN_SECONDS);
		if (exp < iat) {
			throw new IllegalArgumentException("check-in window has ended, no ticket possible");
		}
		UUID jti = UUID.randomUUID();

		JWTClaimsSet claims = new JWTClaimsSet.Builder()
			.jwtID(jti.toString())
			.claim("bid", bookingId)
			.claim("rid", resourceId)
			.claim("tid", terminalId)
			.claim("act", ACT_CHECK_IN)
			.claim("dpk", dpk)
			.claim("bend", bend)
			.issueTime(Date.from(Instant.ofEpochSecond(iat)))
			.notBeforeTime(Date.from(Instant.ofEpochSecond(iat)))
			.expirationTime(Date.from(Instant.ofEpochSecond(exp)))
			.build();
		String token = jws.sign(TYP, claims);
		if (token.length() > MAX_LENGTH) {
			throw new IllegalStateException("ticket JWS longer than " + MAX_LENGTH + " chars");
		}
		return new SignedTicket(token, jti, Instant.ofEpochSecond(iat), Instant.ofEpochSecond(exp));
	}

	private static void requirePositive(long value, String name) {
		if (value <= 0) {
			throw new IllegalArgumentException(name + " must be positive");
		}
	}

	/**
	 * A signed ticket.
	 *
	 * @param jws       the ticket, JWS compact serialization
	 * @param jti       ticket ID (for the audit entry {@code TICKET_ISSUED}, §13.5)
	 * @param issuedAt  {@code iat} (= {@code nbf})
	 * @param expiresAt {@code exp}, returned as {@code expiresAt} by the ticket endpoint (§12.2)
	 */
	public record SignedTicket(String jws, UUID jti, Instant issuedAt, Instant expiresAt) {

		/** Never prints the ticket itself. */
		@Override
		public String toString() {
			return "SignedTicket[jti=" + jti + ", issuedAt=" + issuedAt + ", expiresAt=" + expiresAt + "]";
		}

	}

}
