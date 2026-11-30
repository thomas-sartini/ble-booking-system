package ch.hslu.blebooking.backend.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleJwsService;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * POST /bookings/{id}/tickets (docs/api/ble-protocol.md §12.2, §6, D-S2, D-S3): every check in its order, the window
 * edges, and the content of the ticket and the terminal update, verified with the test-vector backend key.
 * The application clock is a {@link MutableClock}. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@ExtendWith(OutputCaptureExtension.class)
class TicketIssuingIT {

	/** Fixed "now" of every test, a whole second. */
	private static final Instant NOW = Instant.parse("2027-03-01T09:00:00Z");
	/** Default booking: starts in 5 min, 1 h long, so the window is NOW − 5 min … NOW + 55 min. */
	private static final Instant START = NOW.plus(Duration.ofMinutes(5));
	private static final Instant END = START.plus(Duration.ofHours(1));

	private static final String TERMINAL_KEY = BleTestKeys.randomPublicKeyB64u();

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MutableClock clock;

	@Value("${app.jwt.secret}")
	private String secret;

	private final BleJwsService testVectorKey = BleTestKeys.testJws();

	private MockMvc mvc;
	private TestData data;
	private long me;
	private long other;
	private long admin;
	private long locker;
	private long terminal;
	private String deviceKey;
	private long device;
	private long booking;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(NOW);

		me = data.user("me", "STUDENT");
		other = data.user("other", "STUDENT");
		admin = data.user("admin", "ADMIN");
		locker = data.resource("Locker 1", null, "MOBILE", "1.00", "ACTIVE", "Building A");
		terminal = data.terminal(locker, TERMINAL_KEY, "ACTIVE");
		deviceKey = BleTestKeys.randomPublicKeyB64u();
		device = device(me, deviceKey, false);
		booking = data.booking(me, locker, START, END, "BOOKED");
	}

	// --- success and ticket content ---

	@Test
	void issuesTicketWithAllClaims(CapturedOutput output) throws Exception {
		MvcResult result = issue(me, booking, device)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.expiresAt").value("2027-03-01T09:30:00Z"))
			.andExpect(jsonPath("$.terminal.id").value(terminal))
			.andExpect(jsonPath("$.terminal.resourceId").value(locker))
			.andExpect(jsonPath("$.terminal.publicKey").value(TERMINAL_KEY))
			.andReturn();
		String body = result.getResponse().getContentAsString();
		String ticket = JsonPath.read(body, "$.ticket");
		String update = JsonPath.read(body, "$.terminalUpdate");

		// signed with the test-vector backend key, checked with plain java.security
		assertSignedByTestVectorKey(ticket);
		assertSignedByTestVectorKey(update);
		assertThat(header(ticket)).containsExactlyInAnyOrderEntriesOf(
				Map.of("alg", "ES256", "kid", "tk-test", "typ", "bk-ticket+jwt"));
		assertThat(header(update)).containsExactlyInAnyOrderEntriesOf(
				Map.of("alg", "ES256", "kid", "tk-test", "typ", "bk-update+jwt"));

		JWTClaimsSet claims = testVectorKey.verify(ticket, TicketSigningService.TYP);
		assertThat(claims.getClaims().keySet())
			.containsExactlyInAnyOrder("jti", "bid", "rid", "tid", "act", "dpk", "bend", "iat", "nbf", "exp");
		assertThat(claims.getJWTID()).matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
		assertThat(claims.getLongClaim("bid")).isEqualTo(booking);
		assertThat(claims.getLongClaim("rid")).isEqualTo(locker);
		assertThat(claims.getLongClaim("tid")).isEqualTo(terminal);
		assertThat(claims.getStringClaim("act")).isEqualTo("CHECK_IN");
		assertThat(claims.getStringClaim("dpk")).isEqualTo(deviceKey);
		assertThat(claims.getLongClaim("bend")).isEqualTo(END.getEpochSecond());
		assertThat(claims.getIssueTime().toInstant()).isEqualTo(NOW);
		assertThat(claims.getNotBeforeTime().toInstant()).isEqualTo(NOW);
		// exp = min(iat + 1800, bend - 600) = iat + 1800 here
		assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plusSeconds(1800));
		assertThat(ticket.length()).isLessThanOrEqualTo(1024);

		JWTClaimsSet updateClaims = testVectorKey.verify(update, TerminalUpdateSigningService.TYP);
		assertThat(updateClaims.getClaims().keySet()).containsExactlyInAnyOrder("tid", "iat", "ack");
		assertThat(updateClaims.getLongClaim("tid")).isEqualTo(terminal);
		assertThat(updateClaims.getIssueTime().toInstant()).isEqualTo(NOW);
		assertThat(updateClaims.getLongClaim("ack")).isZero();
		assertThat(update.length()).isLessThanOrEqualTo(512);

		// the log names booking, device and jti, never the ticket or the update
		assertThat(output).contains("Ticket issued: booking " + booking + ", device " + device + ", jti "
				+ claims.getJWTID());
		assertThat(output).doesNotContain(ticket).doesNotContain(update)
			.doesNotContain(ticket.split("\\.")[2]).doesNotContain(update.split("\\.")[2]);
	}

	@Test
	void expiryIsTheEndOfTheWindowForShortBookings() throws Exception {
		Instant end = START.plus(Duration.ofMinutes(30)); // window ends at NOW + 25 min
		long shortBooking = data.booking(me, locker, START.plus(Duration.ofDays(1)), end.plus(Duration.ofDays(1)),
				"BOOKED");
		clock.set(NOW.plus(Duration.ofDays(1)));

		String ticket = ticket(issue(me, shortBooking, device).andExpect(status().isOk()));

		JWTClaimsSet claims = testVectorKey.verify(ticket, TicketSigningService.TYP);
		assertThat(claims.getExpirationTime().toInstant())
			.isEqualTo(end.plus(Duration.ofDays(1)).minus(Duration.ofMinutes(10)));
	}

	@Test
	void everyCallIssuesANewTicket() throws Exception {
		String first = ticket(issue(me, booking, device).andExpect(status().isOk()));
		String second = ticket(issue(me, booking, device).andExpect(status().isOk()));

		assertThat(testVectorKey.verify(first, TicketSigningService.TYP).getJWTID())
			.isNotEqualTo(testVectorKey.verify(second, TicketSigningService.TYP).getJWTID());
	}

	@Test
	void secondsAreTruncatedForIat() throws Exception {
		clock.set(NOW.plusMillis(700));
		String ticket = ticket(issue(me, booking, device).andExpect(status().isOk()));
		assertThat(testVectorKey.verify(ticket, TicketSigningService.TYP).getIssueTime().toInstant()).isEqualTo(NOW);
	}

	// --- window edges (D-S3) ---

	@Test
	void windowOpensExactlyTenMinutesBeforeStart() throws Exception {
		Instant opens = START.minus(Duration.ofMinutes(10));

		clock.set(opens.minusSeconds(1));
		issue(me, booking, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_CHECKIN_WINDOW"));

		clock.set(opens);
		String ticket = ticket(issue(me, booking, device).andExpect(status().isOk()));
		assertThat(testVectorKey.verify(ticket, TicketSigningService.TYP).getIssueTime().toInstant()).isEqualTo(opens);
	}

	@Test
	void windowClosesExactlyTenMinutesBeforeEnd() throws Exception {
		Instant closes = END.minus(Duration.ofMinutes(10));

		clock.set(closes);
		MvcResult result = issue(me, booking, device).andExpect(status().isOk()).andReturn();
		JWTClaimsSet claims = testVectorKey.verify(ticket(result), TicketSigningService.TYP);
		assertThat(claims.getIssueTime().toInstant()).isEqualTo(closes);
		assertThat(claims.getExpirationTime().toInstant()).isEqualTo(closes); // exp = bend - 600 = iat

		clock.set(closes.plusSeconds(1));
		issue(me, booking, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_CHECKIN_WINDOW"));

		clock.set(closes.plusMillis(1));
		issue(me, booking, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_CHECKIN_WINDOW"));
	}

	@Test
	void lateArrivalsInsideTheWindowGetATicket() throws Exception {
		clock.set(START.plus(Duration.ofMinutes(40)));
		issue(me, booking, device).andExpect(status().isOk());
	}

	// --- check 1: account ACTIVE ---

	@Test
	void inactiveAccountIsForbiddenBeforeAnyOtherCheck() throws Exception {
		for (String status : new String[] { "DISABLED", "INVITED" }) {
			data.userStatus(me, status);
			// everything else is wrong as well: unknown booking, no device
			issue(me, booking + 1000, null)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			issue(me, booking, device)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
	}

	@Test
	void unknownUserIsForbidden() throws Exception {
		issue(admin + other + me + 1000, booking, device)
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
	}

	// --- request validation ---

	@Test
	void deviceIdIsRequired() throws Exception {
		issue(me, booking, null)
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		post(me, booking, "{broken")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		post(me, booking, "{\"deviceId\":\"abc\"}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
			.post("/bookings/{id}/tickets", booking)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":" + device + "}"))
			.andExpect(status().isUnauthorized());
	}

	// --- check 2: booking exists and is the caller's ---

	@Test
	void foreignOrUnknownBookingIsNotFound() throws Exception {
		long othersDevice = device(other, BleTestKeys.randomPublicKeyB64u(), false);
		issue(other, booking, othersDevice)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		issue(me, booking + 1000, device)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void adminsGetNoTicketForOtherUsersBookings() throws Exception {
		long adminsDevice = device(admin, BleTestKeys.randomPublicKeyB64u(), false);
		issue(admin, booking, adminsDevice, "ADMIN")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void bookingIsCheckedBeforeTheDevice() throws Exception {
		long revoked = device(other, BleTestKeys.randomPublicKeyB64u(), true);
		issue(other, booking, revoked)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	// --- check 3: device ---

	@Test
	void revokedForeignOrUnknownDeviceIsRejected() throws Exception {
		long revoked = device(me, BleTestKeys.randomPublicKeyB64u(), true);
		long othersDevice = device(other, BleTestKeys.randomPublicKeyB64u(), false);

		for (long deviceId : new long[] { revoked, othersDevice, othersDevice + 1000 }) {
			issue(me, booking, deviceId)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("DEVICE_REVOKED"));
		}
	}

	@Test
	void deviceIsCheckedBeforeTheBookingStatus() throws Exception {
		long revoked = device(me, BleTestKeys.randomPublicKeyB64u(), true);
		long cancelled = data.booking(me, locker, START, END, "CANCELLED");
		issue(me, cancelled, revoked)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("DEVICE_REVOKED"));
	}

	// --- check 4: booking status ---

	@Test
	void onlyBookedBookingsGetATicket() throws Exception {
		jdbc.update("DELETE FROM booking");
		for (String status : new String[] { "CHECKED_IN", "COMPLETED", "CANCELLED", "NO_SHOW" }) {
			long id = data.booking(me, locker, START, END, status);
			issue(me, id, device)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("BOOKING_NOT_ACTIVE"));
			jdbc.update("DELETE FROM booking WHERE id = ?", id);
		}
		long booked = data.booking(me, locker, START, END, "BOOKED");
		issue(me, booked, device).andExpect(status().isOk());
	}

	@Test
	void statusIsCheckedBeforeTheWindow() throws Exception {
		long completed = data.booking(me, locker, NOW.minus(Duration.ofDays(1)),
				NOW.minus(Duration.ofDays(1)).plus(Duration.ofHours(1)), "COMPLETED");
		issue(me, completed, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("BOOKING_NOT_ACTIVE"));
	}

	// --- check 5: window ---

	@Test
	void windowIsCheckedBeforeTheTerminal() throws Exception {
		jdbc.update("UPDATE terminal SET status = 'REMOVED'");
		clock.set(START.minus(Duration.ofHours(1)));
		issue(me, booking, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_CHECKIN_WINDOW"));
	}

	// --- check 6: terminal ---

	@Test
	void inactiveRemovedOrMissingTerminalIsRejected() throws Exception {
		for (String status : new String[] { "INACTIVE", "REMOVED" }) {
			jdbc.update("UPDATE terminal SET status = ? WHERE id = ?", status, terminal);
			issue(me, booking, device)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("NO_TERMINAL"));
		}
		jdbc.update("DELETE FROM terminal");
		issue(me, booking, device)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("NO_TERMINAL"));
	}

	@Test
	void replacementTerminalIsUsedAfterRemoved() throws Exception {
		jdbc.update("UPDATE terminal SET status = 'REMOVED' WHERE id = ?", terminal);
		String newKey = BleTestKeys.randomPublicKeyB64u();
		long replacement = data.terminal(locker, newKey, "ACTIVE");

		MvcResult result = issue(me, booking, device)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.terminal.id").value(replacement))
			.andExpect(jsonPath("$.terminal.publicKey").value(newKey))
			.andReturn();
		assertThat(testVectorKey.verify(ticket(result), TicketSigningService.TYP).getLongClaim("tid"))
			.isEqualTo(replacement);
	}

	// --- helpers ---

	private long device(long userId, String publicKey, boolean revoked) {
		return data.device(userId, publicKey, P256.keyId(Base64Url.decode(publicKey)), revoked);
	}

	private ResultActions issue(long userId, long bookingId, Long deviceId) throws Exception {
		return issue(userId, bookingId, deviceId, "STUDENT");
	}

	private ResultActions issue(long userId, long bookingId, Long deviceId, String role) throws Exception {
		return post(userId, bookingId, deviceId == null ? "{}" : "{\"deviceId\":" + deviceId + "}", role);
	}

	private ResultActions post(long userId, long bookingId, String body) throws Exception {
		return post(userId, bookingId, body, "STUDENT");
	}

	private ResultActions post(long userId, long bookingId, String body, String role) throws Exception {
		return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
			.post("/bookings/{id}/tickets", bookingId)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwt.token(secret, role, String.valueOf(userId)))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static String ticket(ResultActions actions) throws Exception {
		return ticket(actions.andReturn());
	}

	private static String ticket(MvcResult result) throws Exception {
		return JsonPath.read(result.getResponse().getContentAsString(), "$.ticket");
	}

	private static Map<String, Object> header(String jws) throws Exception {
		return JSONObjectUtils.parse(new String(Base64Url.decode(jws.split("\\.")[0]), StandardCharsets.UTF_8));
	}

	/** Independent check with java.security and the test-vector public key (not with the backend's own verifier). */
	private static void assertSignedByTestVectorKey(String jws) throws Exception {
		String[] parts = jws.split("\\.");
		Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
		verifier.initVerify(P256.parsePublicKey(BleTestKeys.TEST_PUBLIC_KEY));
		verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertThat(verifier.verify(Base64Url.decode(parts[2]))).as("signature with the test-vector key").isTrue();
	}

}
