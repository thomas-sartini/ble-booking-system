package ch.hslu.blebooking.backend.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * GET /admin/audit-log (FR-07.04): filters, paging, newest first, ADMIN only and read-only. Entries are inserted
 * with SQL. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AuditLogAdminIT {

	private static final Instant T0 = Instant.parse("2027-03-01T09:00:00Z");

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long admin;
	private long alice;
	private String adminAuth;
	private long e1;
	private long e2;
	private long e3;
	private long e4;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		admin = data.user("admin", "ADMIN");
		alice = data.user("alice", "STUDENT");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));

		e1 = entry(admin, "TERMINAL_REGISTERED", "TERMINAL", 7L, "SUCCESS", "{\"resourceId\": 3}", T0);
		e2 = entry(alice, "RECEIPT_REJECTED", "TERMINAL", 7L, "SECURITY", "{\"reason\": \"BAD_SIGNATURE\"}",
				T0.plusSeconds(3600));
		e3 = entry(null, "BOOKING_AUTO_ENDED", "BOOKING", 42L, "WARNING", null, T0.plusSeconds(7200));
		e4 = entry(admin, "RECEIPT_CONFLICT_RESOLVED", "RECEIPT", null, "SUCCESS", "{\"note\": \"ok\"}",
				T0.plusSeconds(10800));
	}

	@Test
	void listsAllEntriesNewestFirstWithActorAndDetails() throws Exception {
		list().andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.page").value(0))
			.andExpect(jsonPath("$.size").value(20))
			.andExpect(jsonPath("$.items[*].id", contains((int) e4, (int) e3, (int) e2, (int) e1)))
			.andExpect(jsonPath("$.items[2].timestamp").value("2027-03-01T10:00:00Z"))
			.andExpect(jsonPath("$.items[2].actorId").value(alice))
			.andExpect(jsonPath("$.items[2].actorUsername").value("alice"))
			.andExpect(jsonPath("$.items[2].action").value("RECEIPT_REJECTED"))
			.andExpect(jsonPath("$.items[2].targetEntity").value("TERMINAL"))
			.andExpect(jsonPath("$.items[2].targetId").value(7))
			.andExpect(jsonPath("$.items[2].outcome").value("SECURITY"))
			.andExpect(jsonPath("$.items[2].details.reason").value("BAD_SIGNATURE"))
			// system entry: no actor, no details
			.andExpect(jsonPath("$.items[1].actorId").value(nullValue()))
			.andExpect(jsonPath("$.items[1].actorUsername").value(nullValue()))
			.andExpect(jsonPath("$.items[1].details").isEmpty())
			.andExpect(jsonPath("$.items[0].targetId").value(nullValue()));
	}

	@Test
	void filtersByActionOutcomeAndActor() throws Exception {
		list("action", "RECEIPT_REJECTED").andExpect(jsonPath("$.total").value(1))
			.andExpect(jsonPath("$.items[*].id", contains((int) e2)));
		list("outcome", "SUCCESS").andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.items[*].id", contains((int) e4, (int) e1)));
		list("actorId", String.valueOf(admin)).andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.items[*].id", contains((int) e4, (int) e1)));
		list("actorId", String.valueOf(admin), "outcome", "SUCCESS", "action", "TERMINAL_REGISTERED")
			.andExpect(jsonPath("$.items[*].id", contains((int) e1)));
		list("action", "NOTHING_LIKE_THIS").andExpect(jsonPath("$.total").value(0))
			.andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void filtersByTimeRangeFromInclusiveToExclusive() throws Exception {
		// 10:00Z ≤ t < 12:00Z, given with a +01:00 offset
		list("from", "2027-03-01T11:00:00+01:00", "to", "2027-03-01T13:00:00+01:00")
			.andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.items[*].id", contains((int) e3, (int) e2)));
		list("from", "2027-03-01T11:00:00Z").andExpect(jsonPath("$.items[*].id", contains((int) e4, (int) e3)));
		list("to", "2027-03-01T10:00:00Z").andExpect(jsonPath("$.items[*].id", contains((int) e1)));
	}

	@Test
	void pagesThroughTheEntries() throws Exception {
		list("size", "3").andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.size").value(3))
			.andExpect(jsonPath("$.items[*].id", contains((int) e4, (int) e3, (int) e2)));
		list("size", "3", "page", "1").andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.items[*].id", contains((int) e1)));
		list("size", "3", "page", "2").andExpect(jsonPath("$.items", hasSize(0)));
		list("size", "100").andExpect(status().isOk());
	}

	@Test
	void rejectsInvalidParameters() throws Exception {
		String[][] invalid = { { "size", "101" }, { "size", "0" }, { "page", "-1" }, { "outcome", "MAYBE" },
				{ "actorId", "abc" }, { "from", "yesterday" },
				{ "from", "2027-03-02T00:00:00Z", "to", "2027-03-01T00:00:00Z" } };
		for (String[] params : invalid) {
			list(params).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
	}

	@Test
	void isReadOnly() throws Exception {
		for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] { post("/admin/audit-log"),
				put("/admin/audit-log"), patch("/admin/audit-log"), delete("/admin/audit-log"),
				delete("/admin/audit-log/{id}", e1) }) {
			int status = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, adminAuth)).andReturn().getResponse()
				.getStatus();
			assertThat(status).as(request.toString()).isIn(404, 405);
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isEqualTo(4);
	}

	@Test
	void nonAdminsAreForbidden() throws Exception {
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			mvc.perform(get("/admin/audit-log").header(HttpHeaders.AUTHORIZATION,
					"Bearer " + TestJwt.token(secret, role, String.valueOf(alice))))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(get("/admin/audit-log")).andExpect(status().isUnauthorized());
	}

	// --- helpers ---

	private ResultActions list(String... params) throws Exception {
		var request = get("/admin/audit-log").header(HttpHeaders.AUTHORIZATION, adminAuth);
		for (int i = 0; i < params.length; i += 2) {
			request.param(params[i], params[i + 1]);
		}
		return mvc.perform(request);
	}

	private long entry(Long actor, String action, String targetEntity, Long targetId, String outcome, String details,
			Instant timestamp) {
		return jdbc.queryForObject("""
				INSERT INTO audit_log (actor_user_id, action, target_entity, "timestamp", details, target_id, outcome)
				VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?) RETURNING id
				""", Long.class, actor, action, targetEntity, utc(timestamp), details, targetId, outcome);
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
