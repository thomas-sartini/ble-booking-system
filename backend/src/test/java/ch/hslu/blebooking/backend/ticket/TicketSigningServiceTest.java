package ch.hslu.blebooking.backend.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;

import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleJwsService;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.CryptoFormatException;
import ch.hslu.blebooking.backend.common.crypto.JwsVerificationException;

class TicketSigningServiceTest {

	private static final Instant NOW = Instant.parse("2026-11-26T13:00:00.700Z");
	private static final long NOW_S = NOW.getEpochSecond();

	private final BleJwsService jws = BleTestKeys.jws("tk-test");
	private final TicketSigningService service = new TicketSigningService(jws, Clock.fixed(NOW, ZoneOffset.UTC));
	private final String dpk = BleTestKeys.randomPublicKeyB64u();

	@Test
	void signsTicketWithAllClaims() throws Exception {
		Instant bookingEnd = NOW.plusSeconds(4 * 3600);

		TicketSigningService.SignedTicket ticket = service.sign(1234, 3, 7, dpk, bookingEnd);

		assertThat(ticket.jws().length()).isLessThanOrEqualTo(1024);
		Map<String, Object> header = JSONObjectUtils
			.parse(new String(Base64Url.decode(ticket.jws().split("\\.")[0]), StandardCharsets.UTF_8));
		assertThat(header).containsExactlyInAnyOrderEntriesOf(
				Map.of("alg", "ES256", "kid", "tk-test", "typ", "bk-ticket+jwt"));

		JWTClaimsSet claims = jws.verify(ticket.jws(), TicketSigningService.TYP);
		assertThat(claims.getClaims().keySet())
			.containsExactlyInAnyOrder("jti", "bid", "rid", "tid", "act", "dpk", "bend", "iat", "nbf", "exp");
		assertThat(claims.getJWTID()).isEqualTo(ticket.jti().toString())
			.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
		assertThat(claims.getLongClaim("bid")).isEqualTo(1234L);
		assertThat(claims.getLongClaim("rid")).isEqualTo(3L);
		assertThat(claims.getLongClaim("tid")).isEqualTo(7L);
		assertThat(claims.getStringClaim("act")).isEqualTo("CHECK_IN");
		assertThat(claims.getStringClaim("dpk")).isEqualTo(dpk);
		assertThat(claims.getLongClaim("bend")).isEqualTo(bookingEnd.getEpochSecond());
		assertThat(claims.getIssueTime().toInstant().getEpochSecond()).isEqualTo(NOW_S);
		assertThat(claims.getNotBeforeTime()).isEqualTo(claims.getIssueTime());
		assertThat(claims.getExpirationTime().toInstant().getEpochSecond()).isEqualTo(NOW_S + 1800);

		assertThat(ticket.issuedAt()).isEqualTo(Instant.ofEpochSecond(NOW_S));
		assertThat(ticket.expiresAt()).isEqualTo(Instant.ofEpochSecond(NOW_S + 1800));
		assertThat(ticket.toString()).doesNotContain(ticket.jws());
	}

	@Test
	void timeClaimsAreIntegerSeconds() throws Exception {
		String payload = new String(Base64Url.decode(service.sign(1, 1, 1, dpk, NOW.plusSeconds(7200)).jws()
			.split("\\.")[1]), StandardCharsets.UTF_8);
		assertThat(payload).contains("\"iat\":" + NOW_S, "\"nbf\":" + NOW_S, "\"exp\":" + (NOW_S + 1800));
	}

	@Test
	void expiryEndsWithCheckInWindowBeforeBookingEnd() throws Exception {
		Instant bookingEnd = NOW.plusSeconds(1200); // window ends in 600 s

		TicketSigningService.SignedTicket ticket = service.sign(1, 1, 1, dpk, bookingEnd);

		long bend = bookingEnd.getEpochSecond();
		assertThat(ticket.expiresAt().getEpochSecond()).isEqualTo(bend - 600);
		assertThat(jws.verify(ticket.jws(), TicketSigningService.TYP).getExpirationTime().toInstant().getEpochSecond())
			.isEqualTo(bend - 600);
	}

	@Test
	void ticketAtTheLastSecondOfTheWindowIsAllowed() {
		Instant bookingEnd = Instant.ofEpochSecond(NOW_S + 600);
		assertThat(service.sign(1, 1, 1, dpk, bookingEnd).expiresAt()).isEqualTo(Instant.ofEpochSecond(NOW_S));
	}

	@Test
	void refusesTicketAfterTheWindow() {
		Instant bookingEnd = Instant.ofEpochSecond(NOW_S + 599);
		assertThatThrownBy(() -> service.sign(1, 1, 1, dpk, bookingEnd)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void everyTicketHasANewJti() {
		Instant bookingEnd = NOW.plusSeconds(7200);
		assertThat(service.sign(1, 1, 1, dpk, bookingEnd).jti()).isNotEqualTo(service.sign(1, 1, 1, dpk, bookingEnd).jti());
	}

	@Test
	void rejectsInvalidDevicePublicKey() {
		byte[] sec1 = Base64Url.decode(dpk);
		sec1[64] ^= 0x01;
		String offCurve = Base64Url.encode(sec1);
		Instant bookingEnd = NOW.plusSeconds(7200);

		assertThatThrownBy(() -> service.sign(1, 1, 1, offCurve, bookingEnd)).isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> service.sign(1, 1, 1, dpk + "=", bookingEnd)).isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> service.sign(1, 1, 1, null, bookingEnd)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsNonPositiveIds() {
		Instant bookingEnd = NOW.plusSeconds(7200);
		assertThatThrownBy(() -> service.sign(0, 1, 1, dpk, bookingEnd)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.sign(1, -1, 1, dpk, bookingEnd)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.sign(1, 1, 0, dpk, bookingEnd)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void ticketIsNotAcceptedAsTerminalUpdate() {
		String ticket = service.sign(1, 1, 1, dpk, NOW.plusSeconds(7200)).jws();
		assertThatThrownBy(() -> jws.verify(ticket, TerminalUpdateSigningService.TYP))
			.isInstanceOf(JwsVerificationException.class)
			.hasMessageContaining("typ");
	}

}
