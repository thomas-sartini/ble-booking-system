package ch.hslu.blebooking.backend.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * FR-07.03: sign-in, sign-out, failed sign-ins and the owner's booking creation (also walk-in) and cancellation are
 * in the audit log, without identifier or password. The clock is Monday 2027-03-01 10:00 in Zurich. No
 * {@code @Transactional}, so the entries of a failed login are checked after a real commit.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
class UserActivityAuditIT {

	private static final String PASSWORD = "secret-test-password";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long anna;
	private long room;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		clock.set(Instant.parse("2027-03-01T09:00:00Z"));
		TestData data = new TestData(jdbc);
		data.deleteAll();
		anna = data.user("anna", "STUDENT", passwordEncoder.encode(PASSWORD));
		room = data.resource("Room", null, "FIXED", "10.00", "ACTIVE", "Building A");
		for (int d = 0; d <= 6; d++) {
			data.window(room, d, "08:00", "18:00", "STUDENT");
		}
	}

	// --- sign-in and sign-out ---

	@Test
	void successfulLoginAndLogoutAreRecorded() throws Exception {
		MvcResult login = login("anna", PASSWORD).andExpect(status().isOk()).andReturn();
		String refreshToken = JsonPath.read(login.getResponse().getContentAsString(), "$.refreshToken");

		logout(refreshToken).andExpect(status().is2xxSuccessful());
		logout(refreshToken).andExpect(status().is2xxSuccessful()); // a repeat changes nothing

		assertThat(entries()).containsExactly(
				entry("LOGIN", anna, anna, "SUCCESS", "{}"),
				entry("LOGOUT", anna, anna, "SUCCESS", "{}"));
	}

	@Test
	void failedLoginsAreRecordedWithTheReasonButNeverTheIdentifierOrPassword() throws Exception {
		login("anna", "wrong-password").andExpect(status().isUnauthorized());
		login("nobody@test.com", PASSWORD).andExpect(status().isUnauthorized());

		assertThat(entries()).containsExactly(
				entry("LOGIN_FAILED", anna, anna, "FAILURE", "{\"reason\": \"WRONG_PASSWORD\"}"),
				entry("LOGIN_FAILED", null, null, "FAILURE", "{\"reason\": \"UNKNOWN_USER\"}"));
		String all = jdbc.queryForObject("SELECT string_agg(details::text, ' ') FROM audit_log", String.class);
		assertThat(all).doesNotContain("nobody", "anna", "wrong-password", PASSWORD);
	}

	@Test
	void reusedRefreshTokenIsRecordedAsPossibleTheft() throws Exception {
		MvcResult login = login("anna", PASSWORD).andExpect(status().isOk()).andReturn();
		String refreshToken = JsonPath.read(login.getResponse().getContentAsString(), "$.refreshToken");

		refresh(refreshToken).andExpect(status().isOk());
		refresh(refreshToken).andExpect(status().isUnauthorized()); // already rotated: all sessions are revoked

		assertThat(entries()).containsExactly(
				entry("LOGIN", anna, anna, "SUCCESS", "{}"),
				entry("REFRESH_TOKEN_REUSED", null, anna, "FAILURE", "{\"action\": \"ALL_SESSIONS_REVOKED\"}"));
	}

	// --- bookings of the owner ---

	@Test
	void bookingCreationAndCancellationByTheOwnerAreRecorded() throws Exception {
		MvcResult created = mvc.perform(post("/bookings").header(HttpHeaders.AUTHORIZATION, bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"resourceId\": " + room
						+ ", \"start\": \"2027-03-02T10:00:00+01:00\", \"end\": \"2027-03-02T11:00:00+01:00\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		long id = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();

		cancel(id).andExpect(status().isNoContent());
		cancel(id).andExpect(status().isNoContent()); // idempotent repeat, not recorded again

		assertThat(entries()).containsExactly(
				entry("BOOKING_CREATED", anna, id, "SUCCESS", "{\"end\": \"2027-03-02T10:00:00Z\", \"price\": \"10.00\", "
						+ "\"start\": \"2027-03-02T09:00:00Z\", \"walkIn\": false, \"bookingId\": " + id
						+ ", \"resourceId\": " + room + "}"),
				entry("BOOKING_CANCELLED", anna, id, "SUCCESS",
						"{\"bookingId\": " + id + ", \"resourceId\": " + room + "}"));
	}

	@Test
	void walkInIsRecordedAsCreatedBooking() throws Exception {
		MvcResult created = mvc.perform(post("/resources/" + room + "/walk-in").header(HttpHeaders.AUTHORIZATION, bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"durationMinutes\": 30}"))
			.andExpect(status().isCreated())
			.andReturn();
		long id = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.id")).longValue();

		List<Map<String, Object>> entries = entries();
		assertThat(entries).hasSize(1);
		assertThat(entries.getFirst()).containsEntry("action", "BOOKING_CREATED").containsEntry("target_id", id);
		assertThat(entries.getFirst().get("details").toString()).contains("\"walkIn\": true");
	}

	// --- helpers ---

	private ResultActions login(String identifier, String password) throws Exception {
		return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"identifier\": \"" + identifier + "\", \"password\": \"" + password + "\"}"));
	}

	private ResultActions logout(String refreshToken) throws Exception {
		return mvc.perform(post("/auth/logout").contentType(MediaType.APPLICATION_JSON)
			.content("{\"refreshToken\": \"" + refreshToken + "\"}"));
	}

	private ResultActions refresh(String refreshToken) throws Exception {
		return mvc.perform(post("/auth/refresh").contentType(MediaType.APPLICATION_JSON)
			.content("{\"refreshToken\": \"" + refreshToken + "\"}"));
	}

	private ResultActions cancel(long bookingId) throws Exception {
		return mvc.perform(delete("/bookings/" + bookingId).header(HttpHeaders.AUTHORIZATION, bearer()));
	}

	private String bearer() {
		return "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(anna));
	}

	private List<Map<String, Object>> entries() {
		return jdbc.queryForList("""
				SELECT action, actor_user_id, target_id, outcome, details::text AS details
				FROM audit_log ORDER BY id""");
	}

	private static Map<String, Object> entry(String action, Long actor, Long target, String outcome, String details) {
		Map<String, Object> row = new java.util.LinkedHashMap<>();
		row.put("action", action);
		row.put("actor_user_id", actor);
		row.put("target_id", target);
		row.put("outcome", outcome);
		row.put("details", details);
		return row;
	}

}
