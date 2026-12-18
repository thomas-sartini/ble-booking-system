package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;

/**
 * GET /admin/receipt-conflicts?status=OPEN and POST /admin/receipt-conflicts/{id}/resolve (docs/api/ble-protocol.md
 * §12.4, §13.2, §13.5). Receipts are inserted with SQL; how they get their conflict reason is covered by
 * {@link ReceiptApplicationIT}. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ReceiptConflictAdminIT {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Instant START = Instant.parse("2027-03-01T09:00:00Z");
	private static final Instant RECEIVED = Instant.parse("2027-03-01T10:00:00Z");

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long admin;
	private long booking;
	private long terminal;
	private String adminAuth;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		admin = data.user("admin", "ADMIN");
		long owner = data.user("owner", "STUDENT");
		long locker = data.resource("Locker 1", null, "MOBILE", "1.00", "ACTIVE", "Building A");
		terminal = data.terminal(locker, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		booking = data.booking(owner, locker, START, START.plus(Duration.ofHours(1)), "COMPLETED");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));
	}

	// --- GET ---

	@Test
	void listsOnlyOpenConflictsOldestFirst() throws Exception {
		UUID newer = receipt(3, "AUTO_END", "AUTO_END", RECEIVED.plusSeconds(60), null);
		UUID older = receipt(2, "CHECK_OUT", "LATE_CHECKOUT", RECEIVED, null);
		receipt(1, "CHECK_IN", null, RECEIVED.minusSeconds(60), null); // no conflict
		receipt(4, "CHECK_OUT", "ALREADY_ENDED", RECEIVED.minusSeconds(120), RECEIVED); // resolved

		list("OPEN").andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[*].receiptId", contains(older.toString(), newer.toString())))
			.andExpect(jsonPath("$[0].tid").value(terminal))
			.andExpect(jsonPath("$[0].en").value(2))
			.andExpect(jsonPath("$[0].act").value("CHECK_OUT"))
			.andExpect(jsonPath("$[0].bid").value(booking))
			.andExpect(jsonPath("$[0].reason").value("LATE_CHECKOUT"))
			.andExpect(jsonPath("$[0].receivedAt").value("2027-03-01T10:00:00Z"))
			.andExpect(jsonPath("$[0].resolvedAt").value(nullValue()))
			.andExpect(jsonPath("$[1].reason").value("AUTO_END"));
	}

	@Test
	void emptyListWithoutConflicts() throws Exception {
		receipt(1, "CHECK_IN", null, RECEIVED, null);
		list("OPEN").andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
	}

	@Test
	void statusMustBeOpen() throws Exception {
		for (String status : new String[] { null, "", "RESOLVED", "open" }) {
			list(status).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
	}

	// --- POST resolve ---

	@Test
	void resolvesWithNoteAndAudits() throws Exception {
		UUID id = receipt(2, "AUTO_END", "AUTO_END", RECEIVED, null);
		Instant before = Instant.now();

		resolve(id.toString(), "{\"note\":\"  Checked with the user, bike returned.  \"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.receiptId").value(id.toString()))
			.andExpect(jsonPath("$.tid").value(terminal))
			.andExpect(jsonPath("$.en").value(2))
			.andExpect(jsonPath("$.act").value("AUTO_END"))
			.andExpect(jsonPath("$.bid").value(booking))
			.andExpect(jsonPath("$.reason").value("AUTO_END"))
			.andExpect(jsonPath("$.resolvedAt").isString());

		Instant resolvedAt = resolvedAt(id);
		assertThat(resolvedAt).isBetween(before.minusSeconds(1), Instant.now().plusSeconds(1));
		list("OPEN").andExpect(jsonPath("$", hasSize(0)));

		List<Map<String, Object>> entries = auditEntries();
		assertThat(entries).hasSize(1);
		Map<String, Object> entry = entries.getFirst();
		assertThat(entry.get("actor_user_id")).isEqualTo(admin);
		assertThat(entry.get("target_entity")).isEqualTo("RECEIPT");
		assertThat(entry.get("target_id")).isNull();
		assertThat(entry.get("outcome")).isEqualTo("SUCCESS");
		JsonNode details = JSON.readTree((String) entry.get("details"));
		assertThat(details.get("receiptId").stringValue()).isEqualTo(id.toString());
		assertThat(details.get("note").stringValue()).isEqualTo("Checked with the user, bike returned.");
	}

	@Test
	void resolveIsIdempotent() throws Exception {
		UUID id = receipt(2, "AUTO_END", "AUTO_END", RECEIVED, null);
		resolve(id.toString(), "{\"note\":\"first\"}").andExpect(status().isOk());
		Instant first = resolvedAt(id);

		resolve(id.toString(), "{\"note\":\"second\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.receiptId").value(id.toString()))
			.andExpect(jsonPath("$.resolvedAt").isString());

		assertThat(resolvedAt(id)).isEqualTo(first);
		assertThat(auditEntries()).hasSize(1); // the second call changes nothing
	}

	@Test
	void unknownOrConflictFreeReceiptIsNotFound() throws Exception {
		UUID clean = receipt(1, "CHECK_IN", null, RECEIVED, null);
		for (String id : new String[] { UUID.randomUUID().toString(), clean.toString(), "not-a-uuid", "42" }) {
			resolve(id, "{\"note\":\"done\"}").andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		}
		assertThat(resolvedAt(clean)).isNull();
		assertThat(auditEntries()).isEmpty();
	}

	@Test
	void noteMustHave1To500Characters() throws Exception {
		UUID id = receipt(2, "AUTO_END", "AUTO_END", RECEIVED, null);
		for (String body : new String[] { "{}", "{\"note\":null}", "{\"note\":\"\"}", "{\"note\":\"   \"}",
				"{\"note\":\"" + "x".repeat(501) + "\"}" }) {
			resolve(id.toString(), body).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		assertThat(resolvedAt(id)).isNull();

		resolve(id.toString(), "{\"note\":\"" + "x".repeat(500) + "\"}").andExpect(status().isOk());
	}

	// --- authorization ---

	@Test
	void nonAdminsAreForbidden() throws Exception {
		UUID id = receipt(2, "AUTO_END", "AUTO_END", RECEIVED, null);
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			String auth = "Bearer " + TestJwt.token(secret, role, new TestData(jdbc).roleUserId(role));
			mvc.perform(get("/admin/receipt-conflicts").param("status", "OPEN").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			mvc.perform(post("/admin/receipt-conflicts/{id}/resolve", id).header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"note\":\"done\"}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
		assertThat(resolvedAt(id)).isNull();
		assertThat(auditEntries()).isEmpty();
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(get("/admin/receipt-conflicts").param("status", "OPEN")).andExpect(status().isUnauthorized());
		mvc.perform(post("/admin/receipt-conflicts/{id}/resolve", UUID.randomUUID())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"note\":\"done\"}")).andExpect(status().isUnauthorized());
	}

	// --- helpers ---

	private ResultActions list(String status) throws Exception {
		var request = get("/admin/receipt-conflicts").header(HttpHeaders.AUTHORIZATION, adminAuth);
		if (status != null) {
			request.param("status", status);
		}
		return mvc.perform(request);
	}

	private ResultActions resolve(String id, String body) throws Exception {
		return mvc.perform(post("/admin/receipt-conflicts/{id}/resolve", id).header(HttpHeaders.AUTHORIZATION, adminAuth)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	/** A stored receipt of the test booking; {@code reason} null = no conflict. */
	private UUID receipt(long eventNumber, String type, String reason, Instant receivedAt, Instant resolvedAt) {
		return jdbc.queryForObject("""
				INSERT INTO receipt (booking_id, terminal_id, event_number, type, operation_id, ticket_jti,
				                     device_key_id, receipt_time, time_quality, signature, raw, received_at,
				                     conflict_reason, conflict_resolved_at)
				VALUES (?, ?, ?, ?, ?, ?, 'dkid-0123456789abcdefg', ?, 'T', 'sig', '{}'::jsonb, ?, ?, ?)
				RETURNING id
				""", UUID.class, booking, terminal, eventNumber, type,
				"AUTO_END".equals(type) ? null : UUID.randomUUID(), "CHECK_IN".equals(type) ? UUID.randomUUID() : null,
				utc(START), utc(receivedAt), reason, resolvedAt == null ? null : utc(resolvedAt));
	}

	private Instant resolvedAt(UUID id) {
		OffsetDateTime value = jdbc.queryForObject("SELECT conflict_resolved_at FROM receipt WHERE id = ?",
				OffsetDateTime.class, id);
		return value == null ? null : value.toInstant();
	}

	private List<Map<String, Object>> auditEntries() {
		return jdbc.queryForList("""
				SELECT actor_user_id, target_entity, target_id, outcome, details::text AS details
				FROM audit_log WHERE action = 'RECEIPT_CONFLICT_RESOLVED' ORDER BY id""");
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
