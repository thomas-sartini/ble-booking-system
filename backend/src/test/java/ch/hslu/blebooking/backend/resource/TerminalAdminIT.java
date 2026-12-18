package ch.hslu.blebooking.backend.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.ZoneOffset;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * POST /admin/terminals, GET /admin/terminals, PATCH /admin/terminals/{id} (docs/api/ble-protocol.md §12.4, §15,
 * D-S8) and the {@link TerminalDirectory} lookup. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class TerminalAdminIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TerminalDirectory directory;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long locker;
	private long room;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		locker = data.resource("Locker 1", null, "MOBILE", "1.00", "ACTIVE", "Building A");
		room = data.resource("Room", null, "FIXED", "0.00", "INACTIVE", "Building D");
	}

	// --- authorization ---

	@Test
	void nonAdminsAreForbidden() throws Exception {
		long terminal = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			String auth = "Bearer " + TestJwt.token(secret, role, new TestData(jdbc).roleUserId(role));
			mvc.perform(post("/admin/terminals").header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(room, BleTestKeys.randomPublicKeyB64u())))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			mvc.perform(get("/admin/terminals").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			mvc.perform(patch("/admin/terminals/{id}", terminal).header(HttpHeaders.AUTHORIZATION, auth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"REMOVED\"}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
		assertThat(terminalCount()).isEqualTo(1);
		assertThat(statusOf(terminal)).isEqualTo("ACTIVE");
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(get("/admin/terminals")).andExpect(status().isUnauthorized());
		mvc.perform(post("/admin/terminals").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized());
	}

	// --- POST /admin/terminals ---

	@Test
	void registersTerminalAndReturnsProvisioningBundle() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long before = Instant.now().getEpochSecond();

		MvcResult result = register(locker, key)
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.terminalId").isNumber())
			.andExpect(jsonPath("$.resourceId").value(locker))
			.andExpect(jsonPath("$.backendKeys", hasSize(1)))
			.andExpect(jsonPath("$.backendKeys[0].kid").value("tk-test"))
			.andExpect(jsonPath("$.backendKeys[0].publicKey").value(BleTestKeys.TEST_PUBLIC_KEY))
			.andReturn();

		long time = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.time")).longValue();
		assertThat(time).isBetween(before, Instant.now().getEpochSecond());
		long id = terminalId(result);
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM terminal WHERE id = ?", id);
		assertThat(row.get("resource_id")).isEqualTo(locker);
		assertThat(row.get("public_key")).isEqualTo(key);
		assertThat(row.get("status")).isEqualTo("ACTIVE");
		assertThat(row.get("created_at")).isNotNull();
	}

	@Test
	void inactiveResourceCanGetATerminal() throws Exception {
		register(room, BleTestKeys.randomPublicKeyB64u()).andExpect(status().isCreated());
	}

	@Test
	void invalidRequestsAreRejected() throws Exception {
		byte[] sec1 = Base64Url.decode(BleTestKeys.randomPublicKeyB64u());
		byte[] offCurve = sec1.clone();
		offCurve[64] ^= 0x01;
		String valid = Base64Url.encode(sec1);

		for (String key : new String[] { Base64Url.encode(offCurve), valid + "=", valid.substring(2), "" }) {
			register(locker, key)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		for (String json : new String[] { "{\"publicKey\":\"" + valid + "\"}", "{\"resourceId\":" + locker + "}",
				"{\"resourceId\":\"abc\",\"publicKey\":\"" + valid + "\"}", "{broken" }) {
			postJson(json)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		assertThat(terminalCount()).isZero();
	}

	@Test
	void unknownResourceIsNotFound() throws Exception {
		register(locker + room + 1000, BleTestKeys.randomPublicKeyB64u())
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void secondTerminalForAResourceIsRejected() throws Exception {
		long first = registeredId(locker, BleTestKeys.randomPublicKeyB64u());

		register(locker, BleTestKeys.randomPublicKeyB64u())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("TERMINAL_EXISTS"));

		setStatus(first, "INACTIVE").andExpect(status().isOk());
		register(locker, BleTestKeys.randomPublicKeyB64u())
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("TERMINAL_EXISTS"));

		assertThat(terminalCount()).isEqualTo(1);
	}

	@Test
	void replacementCanBeRegisteredAfterRemoved() throws Exception {
		long old = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		setStatus(old, "REMOVED").andExpect(status().isOk());

		long replacement = registeredId(locker, BleTestKeys.randomPublicKeyB64u());

		assertThat(replacement).isNotEqualTo(old);
		assertThat(statusOf(old)).isEqualTo("REMOVED");
		assertThat(statusOf(replacement)).isEqualTo("ACTIVE");
		assertThat(directory.findActiveByResource(locker)).hasValueSatisfying(t -> assertThat(t.id()).isEqualTo(replacement));

		// and once more: two REMOVED terminals for one resource are fine
		setStatus(replacement, "REMOVED").andExpect(status().isOk());
		registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		assertThat(terminalCount()).isEqualTo(3);
	}

	// --- PATCH /admin/terminals/{id} ---

	@Test
	void activeAndInactiveCanBeSwitched() throws Exception {
		long id = registeredId(locker, BleTestKeys.randomPublicKeyB64u());

		setStatus(id, "INACTIVE")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.status").value("INACTIVE"))
			.andExpect(jsonPath("$.resourceName").value("Locker 1"));
		assertThat(statusOf(id)).isEqualTo("INACTIVE");

		setStatus(id, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
		assertThat(statusOf(id)).isEqualTo("ACTIVE");
	}

	@Test
	void sameStatusAgainIsNoChange() throws Exception {
		long id = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		setStatus(id, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
		setStatus(id, "INACTIVE").andExpect(status().isOk());
		setStatus(id, "INACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
	}

	@Test
	void activeAndInactiveCanBeRemoved() throws Exception {
		long active = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		long inactive = registeredId(room, BleTestKeys.randomPublicKeyB64u());
		setStatus(inactive, "INACTIVE");

		setStatus(active, "REMOVED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REMOVED"));
		setStatus(inactive, "REMOVED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REMOVED"));

		assertThat(statusOf(active)).isEqualTo("REMOVED");
		assertThat(statusOf(inactive)).isEqualTo("REMOVED");
	}

	@Test
	void removedIsFinal() throws Exception {
		long id = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		setStatus(id, "REMOVED");

		for (String target : new String[] { "ACTIVE", "INACTIVE" }) {
			setStatus(id, target)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		setStatus(id, "REMOVED").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REMOVED"));
		assertThat(statusOf(id)).isEqualTo("REMOVED");
	}

	@Test
	void invalidStatusIsRejected() throws Exception {
		long id = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		for (String json : new String[] { "{\"status\":\"removed\"}", "{\"status\":\"DELETED\"}", "{}",
				"{\"status\":null}", "{broken" }) {
			mvc.perform(patch("/admin/terminals/{id}", id).header(HttpHeaders.AUTHORIZATION, admin())
				.contentType(MediaType.APPLICATION_JSON)
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		assertThat(statusOf(id)).isEqualTo("ACTIVE");
	}

	@Test
	void unknownTerminalIsNotFound() throws Exception {
		setStatus(999_999, "INACTIVE")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	// --- GET /admin/terminals ---

	@Test
	void listsAllTerminalsNewestFirst() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long removed = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		setStatus(removed, "REMOVED");
		long current = registeredId(locker, key);
		long other = registeredId(room, BleTestKeys.randomPublicKeyB64u());

		mvc.perform(get("/admin/terminals").header(HttpHeaders.AUTHORIZATION, admin()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(3)))
			.andExpect(jsonPath("$[*].id").value(contains((int) other, (int) current, (int) removed)))
			.andExpect(jsonPath("$[1].resourceId").value(locker))
			.andExpect(jsonPath("$[1].resourceName").value("Locker 1"))
			.andExpect(jsonPath("$[1].status").value("ACTIVE"))
			.andExpect(jsonPath("$[1].publicKeyFingerprint").value(P256.keyId(Base64Url.decode(key))))
			.andExpect(jsonPath("$[1].lastEventNumber").value(nullValue()))
			.andExpect(jsonPath("$[1].lastReceiptAt").value(nullValue()))
			.andExpect(jsonPath("$[1].createdAt").value(notNullValue()))
			.andExpect(jsonPath("$[1].publicKey").doesNotExist())
			.andExpect(jsonPath("$[2].status").value("REMOVED"));
	}

	@Test
	void listAndStatusChangeShowTheLastStoredReceipt() throws Exception {
		long terminal = registeredId(locker, BleTestKeys.randomPublicKeyB64u());
		long other = registeredId(room, BleTestKeys.randomPublicKeyB64u());
		TestData data = new TestData(jdbc);
		long booking = data.booking(data.user("alice", "STUDENT"), locker, Instant.parse("2026-11-26T12:00:00Z"),
				Instant.parse("2026-11-26T13:00:00Z"), "COMPLETED");
		receipt(booking, terminal, 1, "CHECK_IN", Instant.parse("2026-11-26T12:01:00Z"));
		receipt(booking, terminal, 3, "CHECK_OUT", Instant.parse("2026-11-26T12:30:00Z"));
		// the latest upload need not carry the highest number (out of order, §13.2)
		receipt(booking, terminal, 2, "CHECK_OUT", Instant.parse("2026-11-26T12:45:00Z"));

		mvc.perform(get("/admin/terminals").header(HttpHeaders.AUTHORIZATION, admin()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[1].id").value(terminal))
			.andExpect(jsonPath("$[1].lastEventNumber").value(3))
			.andExpect(jsonPath("$[1].lastReceiptAt").value("2026-11-26T12:45:00Z"))
			.andExpect(jsonPath("$[0].id").value(other))
			.andExpect(jsonPath("$[0].lastEventNumber").value(nullValue()))
			.andExpect(jsonPath("$[0].lastReceiptAt").value(nullValue()));
		setStatus(terminal, "INACTIVE")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.lastEventNumber").value(3))
			.andExpect(jsonPath("$.lastReceiptAt").value("2026-11-26T12:45:00Z"));
	}

	// --- TerminalDirectory ---

	@Test
	void directoryFindsOnlyTheActiveTerminal() throws Exception {
		assertThat(directory.findActiveByResource(locker)).isEmpty();

		String key = BleTestKeys.randomPublicKeyB64u();
		long id = registeredId(locker, key);
		assertThat(directory.findActiveByResource(locker)).contains(new ActiveTerminal(id, locker, key));
		assertThat(directory.findActiveByResource(room)).isEmpty();

		setStatus(id, "INACTIVE");
		assertThat(directory.findActiveByResource(locker)).isEmpty();
		setStatus(id, "ACTIVE");
		assertThat(directory.findActiveByResource(locker)).isPresent();
		setStatus(id, "REMOVED");
		assertThat(directory.findActiveByResource(locker)).isEmpty();
	}

	// --- helpers ---

	private ResultActions register(long resourceId, String publicKey) throws Exception {
		return postJson(body(resourceId, publicKey));
	}

	private ResultActions postJson(String json) throws Exception {
		return mvc.perform(post("/admin/terminals").header(HttpHeaders.AUTHORIZATION, admin())
			.contentType(MediaType.APPLICATION_JSON)
			.content(json));
	}

	private void receipt(long booking, long terminal, long eventNumber, String type, Instant receivedAt) {
		jdbc.update("""
				INSERT INTO receipt (booking_id, terminal_id, event_number, type, operation_id, ticket_jti,
				                     device_key_id, receipt_time, time_quality, signature, raw, received_at)
				VALUES (?, ?, ?, ?, ?, ?, 'dkid-0123456789abcdefg', ?, 'T', 'sig', '{}'::jsonb, ?)
				""", booking, terminal, eventNumber, type, UUID.randomUUID(),
				"CHECK_IN".equals(type) ? UUID.randomUUID() : null, receivedAt.atOffset(ZoneOffset.UTC),
				receivedAt.atOffset(ZoneOffset.UTC));
	}

	private long registeredId(long resourceId, String publicKey) throws Exception {
		return terminalId(register(resourceId, publicKey).andExpect(status().isCreated()).andReturn());
	}

	private ResultActions setStatus(long terminalId, String status) throws Exception {
		return mvc.perform(patch("/admin/terminals/{id}", terminalId).header(HttpHeaders.AUTHORIZATION, admin())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\":\"" + status + "\"}"));
	}

	private static String body(long resourceId, String publicKey) {
		return "{\"resourceId\":" + resourceId + ",\"publicKey\":\"" + publicKey + "\"}";
	}

	private String admin() {
		return "Bearer " + TestJwt.token(secret, "ADMIN", new TestData(jdbc).roleUserId("ADMIN"));
	}

	private static long terminalId(MvcResult result) throws Exception {
		return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.terminalId")).longValue();
	}

	private int terminalCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM terminal", Integer.class);
	}

	private String statusOf(long terminalId) {
		return jdbc.queryForObject("SELECT status FROM terminal WHERE id = ?", String.class, terminalId);
	}

}
