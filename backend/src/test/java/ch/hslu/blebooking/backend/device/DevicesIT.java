package ch.hslu.blebooking.backend.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.util.Arrays;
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
 * POST /devices, GET /devices, DELETE /devices/{id} (docs/api/ble-protocol.md §12.1, D-S11) and the
 * {@link DeviceDirectory} lookup. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class DevicesIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private DeviceDirectory directory;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long me;
	private long other;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		me = data.user("me", "STUDENT");
		other = data.user("other", "STUDENT");
	}

	// --- POST /devices ---

	@Test
	void registersDevice() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();

		MvcResult result = register(me, "Pixel 8", key)
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNumber())
			.andExpect(jsonPath("$.keyId").value(P256.keyId(Base64Url.decode(key))))
			.andExpect(jsonPath("$.name").value("Pixel 8"))
			.andExpect(jsonPath("$.createdAt").value(notNullValue()))
			.andExpect(jsonPath("$.revokedAt").value(nullValue()))
			.andExpect(jsonPath("$.publicKey").doesNotExist())
			.andReturn();

		long id = id(result);
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM device WHERE id = ?", id);
		assertThat(row.get("user_id")).isEqualTo(me);
		assertThat(row.get("public_key")).isEqualTo(key);
		assertThat((String) row.get("key_id")).hasSize(22);
		assertThat(row.get("revoked_at")).isNull();
	}

	@Test
	void reRegisteringOwnKeyIsIdempotent() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long id = id(register(me, "Pixel 8", key).andExpect(status().isCreated()).andReturn());

		register(me, "Other name", key)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.name").value("Pixel 8"))
			.andExpect(jsonPath("$.revokedAt").value(nullValue()));

		assertThat(deviceCount()).isEqualTo(1);
	}

	@Test
	void reRegisteringRevokedOwnKeyDoesNotReactivateIt() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long id = id(register(me, "Pixel 8", key).andReturn());
		revoke(me, id).andExpect(status().isNoContent());

		register(me, "Pixel 8", key)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.revokedAt").value(notNullValue()));

		assertThat(directory.findActive(id, me)).isEmpty();
		assertThat(deviceCount()).isEqualTo(1);
	}

	@Test
	void keyOfAnotherUserIsRejected() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		register(other, "Their phone", key).andExpect(status().isCreated());

		register(me, "My phone", key)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("DEVICE_EXISTS"));

		assertThat(deviceCount()).isEqualTo(1);
	}

	@Test
	void revokedKeyOfAnotherUserIsStillRejected() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long theirs = id(register(other, "Their phone", key).andReturn());
		revoke(other, theirs).andExpect(status().isNoContent());

		register(me, "My phone", key)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("DEVICE_EXISTS"));
	}

	@Test
	void invalidKeysAreRejected() throws Exception {
		byte[] sec1 = Base64Url.decode(BleTestKeys.randomPublicKeyB64u());
		byte[] offCurve = sec1.clone();
		offCurve[64] ^= 0x01;
		byte[] compressed = Arrays.copyOf(sec1, 33);
		compressed[0] = 0x02;
		String valid = Base64Url.encode(sec1);

		for (String key : new String[] {
				Base64Url.encode(offCurve), // not a point on P-256
				Base64Url.encode(compressed), // compressed form
				Base64Url.encode(new byte[65]), // zero point
				valid + "=", // padding
				java.util.Base64.getEncoder().encodeToString(sec1), // standard base64 with padding
				valid.substring(1), // too short
				"", // empty
		}) {
			register(me, "Phone", key)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		postJson(me, "{\"name\":\"Phone\"}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

		assertThat(deviceCount()).isZero();
	}

	@Test
	void invalidNamesAreRejected() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		for (String name : new String[] { "", "   ", "x".repeat(65) }) {
			register(me, name, key)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		postJson(me, "{\"publicKey\":\"" + key + "\"}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		postJson(me, "{not json")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

		assertThat(deviceCount()).isZero();

		register(me, "x".repeat(64), key).andExpect(status().isCreated());
	}

	@Test
	void fourthDeviceRevokesTheOldestActiveOne() throws Exception {
		long first = id(register(me, "First", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long second = id(register(me, "Second", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long third = id(register(me, "Third", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long othersDevice = id(register(other, "Theirs", BleTestKeys.randomPublicKeyB64u()).andReturn());

		long fourth = id(register(me, "Fourth", BleTestKeys.randomPublicKeyB64u())
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.revokedAt").value(nullValue()))
			.andReturn());

		assertThat(revokedAt(first)).isNotNull();
		assertThat(activeIds(me)).containsExactlyInAnyOrder(second, third, fourth);
		assertThat(revokedAt(othersDevice)).isNull();

		long fifth = id(register(me, "Fifth", BleTestKeys.randomPublicKeyB64u()).andReturn());
		assertThat(activeIds(me)).containsExactlyInAnyOrder(third, fourth, fifth);
	}

	@Test
	void revokedDevicesDoNotCountTowardsTheLimit() throws Exception {
		long first = id(register(me, "First", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long second = id(register(me, "Second", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long third = id(register(me, "Third", BleTestKeys.randomPublicKeyB64u()).andReturn());
		revoke(me, second).andExpect(status().isNoContent());

		long fourth = id(register(me, "Fourth", BleTestKeys.randomPublicKeyB64u()).andReturn());

		assertThat(activeIds(me)).containsExactlyInAnyOrder(first, third, fourth);
	}

	@Test
	void idempotentReRegistrationDoesNotRevokeAnything() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long first = id(register(me, "First", key).andReturn());
		long second = id(register(me, "Second", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long third = id(register(me, "Third", BleTestKeys.randomPublicKeyB64u()).andReturn());

		register(me, "First", key).andExpect(status().isOk());

		assertThat(activeIds(me)).containsExactlyInAnyOrder(first, second, third);
	}

	// --- GET /devices ---

	@Test
	void listsOwnDevicesNewestFirstIncludingRevoked() throws Exception {
		long first = id(register(me, "First", BleTestKeys.randomPublicKeyB64u()).andReturn());
		long second = id(register(me, "Second", BleTestKeys.randomPublicKeyB64u()).andReturn());
		register(other, "Theirs", BleTestKeys.randomPublicKeyB64u());
		revoke(me, first);

		mvc.perform(get("/devices").header(HttpHeaders.AUTHORIZATION, bearer(me)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[*].id").value(contains((int) second, (int) first)))
			.andExpect(jsonPath("$[0].revokedAt").value(nullValue()))
			.andExpect(jsonPath("$[1].revokedAt").value(notNullValue()))
			.andExpect(jsonPath("$[0].keyId").isString())
			.andExpect(jsonPath("$[0].publicKey").doesNotExist());
	}

	@Test
	void listIsEmptyWithoutDevices() throws Exception {
		mvc.perform(get("/devices").header(HttpHeaders.AUTHORIZATION, bearer(me)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));
	}

	// --- DELETE /devices/{id} ---

	@Test
	void revokeIsIdempotent() throws Exception {
		long id = id(register(me, "Phone", BleTestKeys.randomPublicKeyB64u()).andReturn());

		revoke(me, id).andExpect(status().isNoContent());
		Timestamp firstRevocation = revokedAt(id);
		assertThat(firstRevocation).isNotNull();

		revoke(me, id).andExpect(status().isNoContent());
		assertThat(revokedAt(id)).isEqualTo(firstRevocation);
	}

	@Test
	void foreignOrUnknownDeviceIsNotFound() throws Exception {
		long theirs = id(register(other, "Theirs", BleTestKeys.randomPublicKeyB64u()).andReturn());

		revoke(me, theirs)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		revoke(me, theirs + 1000)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));

		assertThat(revokedAt(theirs)).isNull();
	}

	// --- authentication ---

	@Test
	void endpointsRequireAuthentication() throws Exception {
		mvc.perform(get("/devices")).andExpect(status().isUnauthorized());
		mvc.perform(post("/devices").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized());
		mvc.perform(delete("/devices/1")).andExpect(status().isUnauthorized());
	}

	// --- DeviceDirectory ---

	@Test
	void directoryFindsOnlyOwnActiveDevices() throws Exception {
		String key = BleTestKeys.randomPublicKeyB64u();
		long mine = id(register(me, "Mine", key).andReturn());
		long revoked = id(register(me, "Old", BleTestKeys.randomPublicKeyB64u()).andReturn());
		revoke(me, revoked);

		assertThat(directory.findActive(mine, me))
			.contains(new ActiveDevice(mine, key, P256.keyId(Base64Url.decode(key))));
		assertThat(directory.findActive(mine, other)).isEmpty();
		assertThat(directory.findActive(revoked, me)).isEmpty();
		assertThat(directory.findActive(mine + 1000, me)).isEmpty();
	}

	// --- helpers ---

	private ResultActions register(long userId, String name, String publicKey) throws Exception {
		return postJson(userId, "{\"name\":\"" + name + "\",\"publicKey\":\"" + publicKey + "\"}");
	}

	private ResultActions postJson(long userId, String body) throws Exception {
		return mvc.perform(post("/devices")
			.header(HttpHeaders.AUTHORIZATION, bearer(userId))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions revoke(long userId, long deviceId) throws Exception {
		return mvc.perform(delete("/devices/{id}", deviceId).header(HttpHeaders.AUTHORIZATION, bearer(userId)));
	}

	private String bearer(long userId) {
		return "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(userId));
	}

	private static long id(MvcResult result) throws Exception {
		return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
	}

	private int deviceCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM device", Integer.class);
	}

	private Timestamp revokedAt(long deviceId) {
		return jdbc.queryForObject("SELECT revoked_at FROM device WHERE id = ?", Timestamp.class, deviceId);
	}

	private List<Long> activeIds(long userId) {
		return jdbc.queryForList("SELECT id FROM device WHERE user_id = ? AND revoked_at IS NULL", Long.class, userId);
	}

}
