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
import ch.hslu.blebooking.backend.common.crypto.JwsVerificationException;

class TerminalUpdateSigningServiceTest {

	private static final Instant NOW = Instant.parse("2026-11-26T13:00:00.250Z");

	private final BleJwsService jws = BleTestKeys.jws("tk-test");
	private final TerminalUpdateSigningService service =
			new TerminalUpdateSigningService(jws, Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void signsUpdateWithExactlyTidIatAck() throws Exception {
		TerminalUpdateSigningService.SignedTerminalUpdate update = service.sign(7, 42);

		assertThat(update.jws().length()).isLessThanOrEqualTo(512);
		Map<String, Object> header = JSONObjectUtils
			.parse(new String(Base64Url.decode(update.jws().split("\\.")[0]), StandardCharsets.UTF_8));
		assertThat(header).containsExactlyInAnyOrderEntriesOf(
				Map.of("alg", "ES256", "kid", "tk-test", "typ", "bk-update+jwt"));

		JWTClaimsSet claims = jws.verify(update.jws(), TerminalUpdateSigningService.TYP);
		assertThat(claims.getClaims().keySet()).containsExactlyInAnyOrder("tid", "iat", "ack");
		assertThat(claims.getLongClaim("tid")).isEqualTo(7L);
		assertThat(claims.getLongClaim("ack")).isEqualTo(42L);
		assertThat(claims.getIssueTime().toInstant()).isEqualTo(Instant.ofEpochSecond(NOW.getEpochSecond()));

		assertThat(update.terminalId()).isEqualTo(7);
		assertThat(update.ack()).isEqualTo(42);
		assertThat(update.issuedAt()).isEqualTo(Instant.ofEpochSecond(NOW.getEpochSecond()));
	}

	@Test
	void ackZeroMeansNothingStored() throws Exception {
		JWTClaimsSet claims = jws.verify(service.sign(7, 0).jws(), TerminalUpdateSigningService.TYP);
		assertThat(claims.getLongClaim("ack")).isZero();
	}

	@Test
	void rejectsInvalidInput() {
		assertThatThrownBy(() -> service.sign(0, 1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.sign(7, -1)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void updateIsNotAcceptedAsTicket() {
		String update = service.sign(7, 1).jws();
		assertThatThrownBy(() -> jws.verify(update, TicketSigningService.TYP))
			.isInstanceOf(JwsVerificationException.class)
			.hasMessageContaining("typ");
	}

}
