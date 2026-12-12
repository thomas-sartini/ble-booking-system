package ch.hslu.blebooking.backend.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleJwsService;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.EcdsaSignatures;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * POST /terminal-receipts (docs/api/ble-protocol.md §12.3, §13.1, §13.5): every status and reason, couriers,
 * acknowledgements without gaps, order independence, batch limits, rate limit and the shared test vectors.
 * No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
class ReceiptUploadIT {

	private static final Instant NOW = Instant.parse("2027-03-01T09:00:00Z");
	private static final Instant START = NOW.minus(Duration.ofMinutes(30));
	private static final Instant END = NOW.plus(Duration.ofMinutes(30));
	private static final JsonMapper JSON = JsonMapper.builder().build();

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
	private long courier;
	private long otherCourier;
	private long locker;
	private long booking;
	private TestTerminal terminal;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(NOW);

		courier = data.user("courier", "STUDENT");
		otherCourier = data.user("other", "STUDENT");
		long owner = data.user("owner", "STUDENT");
		locker = data.resource("Locker 1", null, "MOBILE", "1.00", "ACTIVE", "Building A");
		booking = data.booking(owner, locker, START, END, "BOOKED");
		// the receipts carry this dkid, so they are the owner's (no WRONG_DEVICE, §13.2)
		data.device(owner, BleTestKeys.randomPublicKeyB64u(), TestTerminal.DKID, false);
		terminal = TestTerminal.register(data, locker, "ACTIVE");
	}

	// --- ACCEPTED ---

	@Test
	void allThreeEventTypesAreStoredAndAcknowledged() throws Exception {
		String checkIn = terminal.checkIn(1, booking);
		String checkOut = terminal.checkOut(2, booking);
		String autoEnd = terminal.autoEnd(3, booking);

		String body = upload(courier, checkIn, checkOut, autoEnd)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.results.length()").value(3))
			.andExpect(results("status", List.of("ACCEPTED", "ACCEPTED", "ACCEPTED")))
			.andExpect(results("en", List.of(1, 2, 3)))
			.andExpect(jsonPath("$.results[0].tid").value(terminal.id))
			.andExpect(jsonPath("$.results[0].reason").doesNotExist())
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).containsExactly(Map.of("tid", terminal.id, "ack", 3L));

		Map<String, Object> row = jdbc.queryForMap("""
				SELECT booking_id, type, operation_id, ticket_jti, device_key_id, receipt_time, time_quality,
				       signature, raw ->> 'sig' AS raw_sig, conflict_reason
				FROM receipt WHERE terminal_id = ? AND event_number = 1""", terminal.id);
		JsonNode sent = JSON.readTree(checkIn);
		assertThat(row.get("booking_id")).isEqualTo(booking);
		assertThat(row.get("type")).isEqualTo("CHECK_IN");
		assertThat(row.get("operation_id")).hasToString(sent.get("op").stringValue());
		assertThat(row.get("ticket_jti")).hasToString(sent.get("jti").stringValue());
		assertThat(row.get("device_key_id")).isEqualTo(TestTerminal.DKID);
		assertThat(((java.sql.Timestamp) row.get("receipt_time")).toInstant())
			.isEqualTo(Instant.ofEpochSecond(sent.get("ts").longValue()));
		assertThat(row.get("time_quality")).isEqualTo("T");
		assertThat(row.get("signature")).isEqualTo(sent.get("sig").stringValue()).isEqualTo(row.get("raw_sig"));
		assertThat(row.get("conflict_reason")).isNull();
		assertThat(jdbc.queryForObject("SELECT operation_id FROM receipt WHERE event_number = 3", Object.class))
			.isNull();

		// §13.5: RECEIPT_ACCEPTED, SUCCESS, details tid, en, act, bookingId; actor = courier
		assertThat(audit("RECEIPT_ACCEPTED")).hasSize(3);
		Map<String, Object> entry = audit("RECEIPT_ACCEPTED").getFirst();
		assertThat(entry.get("outcome")).isEqualTo("SUCCESS");
		assertThat(entry.get("actor_user_id")).isEqualTo(courier);
		assertThat(JSON.readTree((String) entry.get("details")).propertyNames())
			.containsExactlyInAnyOrder("tid", "en", "act", "bookingId");
	}

	@Test
	void bookingConflictsAreAcceptedAndAuditedAsWarning() throws Exception {
		jdbc.update("UPDATE booking SET status = 'CANCELLED' WHERE id = ?", booking);

		String body = upload(courier, terminal.checkIn(1, booking))
			.andExpect(jsonPath("$.results[0].status").value("ACCEPTED"))
			.andExpect(jsonPath("$.results[0].reason").doesNotExist())
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).containsExactly(Map.of("tid", terminal.id, "ack", 1L));
		assertThat(jdbc.queryForObject("SELECT conflict_reason FROM receipt", String.class))
			.isEqualTo("BOOKING_CANCELLED");
		assertThat(data.bookingStatus(booking)).isEqualTo("CANCELLED");
		assertThat(audit("RECEIPT_ACCEPTED")).hasSize(1);
		List<Map<String, Object>> conflicts = audit("RECEIPT_CONFLICT");
		assertThat(conflicts).hasSize(1);
		assertThat(conflicts.getFirst().get("outcome")).isEqualTo("WARNING");
		assertThat(JSON.readTree((String) conflicts.getFirst().get("details")).get("reason").stringValue())
			.isEqualTo("BOOKING_CANCELLED");
		assertThat(audit("RECEIPT_REJECTED")).isEmpty();
	}

	@Test
	void receiptsAreAppliedToTheBooking() throws Exception {
		upload(courier, terminal.checkOut(2, booking), terminal.checkIn(1, booking));

		Map<String, Object> row = jdbc.queryForMap("SELECT status, end_reason FROM booking WHERE id = ?", booking);
		assertThat(row).containsEntry("status", "COMPLETED").containsEntry("end_reason", "CHECK_OUT");
		assertThat(jdbc.queryForList("SELECT conflict_reason FROM receipt", String.class)).containsOnlyNulls();
		assertThat(audit("RECEIPT_CONFLICT")).hasSize(1); // OUT_OF_ORDER at the time of the upload
	}

	@Test
	void inactiveTerminalStillDeliversItsReceipts() throws Exception {
		jdbc.update("UPDATE terminal SET status = 'INACTIVE' WHERE id = ?", terminal.id);

		String body = upload(courier, terminal.checkIn(1, booking))
			.andExpect(jsonPath("$.results[0].status").value("ACCEPTED"))
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).containsExactly(Map.of("tid", terminal.id, "ack", 1L));
	}

	// --- DUPLICATE ---

	@Test
	void sameReceiptFromAnotherCourierIsADuplicateAndStillGetsAnUpdate() throws Exception {
		String receipt = terminal.checkIn(1, booking);
		upload(courier, receipt).andExpect(jsonPath("$.results[0].status").value("ACCEPTED"));

		String body = upload(otherCourier, receipt)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.results[0].status").value("DUPLICATE"))
			.andExpect(jsonPath("$.results[0].reason").doesNotExist())
			.andReturn().getResponse().getContentAsString();
		assertThat(updates(body)).containsExactly(Map.of("tid", terminal.id, "ack", 1L));

		// same content with the other valid signature encoding (high-S, §3.3) and other key order and extra fields
		Map<String, Object> variant = new LinkedHashMap<>(JSON.readValue(receipt, Map.class));
		variant.put("sig", TestTerminal.highS((String) variant.get("sig")));
		variant.put("courierNote", "ignored");
		Map<String, Object> reordered = new LinkedHashMap<>();
		new ArrayList<>(variant.keySet()).reversed().forEach(k -> reordered.put(k, variant.get(k)));
		upload(otherCourier, JSON.writeValueAsString(reordered))
			.andExpect(jsonPath("$.results[0].status").value("DUPLICATE"));

		assertThat(receiptCount()).isEqualTo(1);
		assertThat(audit("RECEIPT_ACCEPTED")).hasSize(1);
		assertThat(audit("RECEIPT_REJECTED")).isEmpty();
	}

	@Test
	void duplicateInsideOneRequest() throws Exception {
		String receipt = terminal.checkIn(1, booking);

		upload(courier, receipt, receipt)
			.andExpect(results("status", List.of("ACCEPTED", "DUPLICATE")));
	}

	@Test
	void concurrentCouriersStoreAnEventOnce() throws Exception {
		String receipt = terminal.checkIn(1, booking);
		int couriers = 8;
		List<Long> users = new ArrayList<>();
		for (int i = 0; i < couriers; i++) {
			users.add(data.user("courier" + i, "STUDENT"));
		}
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(couriers);
		try {
			List<Future<String>> results = new ArrayList<>();
			for (long user : users) {
				Callable<String> call = () -> {
					start.await();
					return JsonPath.read(upload(user, receipt).andExpect(status().isOk())
						.andReturn().getResponse().getContentAsString(), "$.results[0].status");
				};
				results.add(pool.submit(call));
			}
			start.countDown();
			List<String> statuses = new ArrayList<>();
			for (Future<String> result : results) {
				statuses.add(result.get());
			}
			assertThat(statuses).containsOnlyOnce("ACCEPTED").filteredOn("DUPLICATE"::equals).hasSize(couriers - 1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(receiptCount()).isEqualTo(1);
	}

	// --- REJECTED ---

	@Test
	void sameEventNumberWithOtherContentIsAnEventConflict() throws Exception {
		upload(courier, terminal.checkIn(1, booking));
		String other = terminal.checkOut(1, booking); // validly signed by the terminal, other content

		String body = upload(otherCourier, other)
			.andExpect(jsonPath("$.results[0].status").value("REJECTED"))
			.andExpect(jsonPath("$.results[0].reason").value("EVENT_CONFLICT"))
			.andExpect(jsonPath("$.results[0].tid").value(terminal.id))
			.andExpect(jsonPath("$.results[0].en").value(1))
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).isEmpty();
		assertThat(jdbc.queryForObject("SELECT type FROM receipt WHERE event_number = 1", String.class))
			.isEqualTo("CHECK_IN");
		assertRejectionAudited(otherCourier, "EVENT_CONFLICT");
	}

	@Test
	void unknownTerminal() throws Exception {
		TestTerminal unknown = new TestTerminal(terminal.id + 1000, locker, P256.generateKeyPair());

		upload(courier, unknown.checkIn(1, booking))
			.andExpect(jsonPath("$.results[0].status").value("REJECTED"))
			.andExpect(jsonPath("$.results[0].reason").value("UNKNOWN_TERMINAL"))
			.andExpect(jsonPath("$.terminalUpdates").isEmpty());
		assertRejectionAudited(courier, "UNKNOWN_TERMINAL");
	}

	@Test
	void removedTerminal() throws Exception {
		jdbc.update("UPDATE terminal SET status = 'REMOVED' WHERE id = ?", terminal.id);

		upload(courier, terminal.checkIn(1, booking))
			.andExpect(jsonPath("$.results[0].reason").value("TERMINAL_REMOVED"))
			.andExpect(jsonPath("$.terminalUpdates").isEmpty());
		assertThat(receiptCount()).isZero();
		assertRejectionAudited(courier, "TERMINAL_REMOVED");
	}

	@Test
	void invalidSignatures() throws Exception {
		TestTerminal impostor = new TestTerminal(terminal.id, locker, P256.generateKeyPair());
		Map<String, Object> tampered = new LinkedHashMap<>(JSON.readValue(terminal.checkIn(2, booking), Map.class));
		tampered.put("en", 3);
		Map<String, Object> rZero = new LinkedHashMap<>(JSON.readValue(terminal.checkIn(4, booking), Map.class));
		rZero.put("sig", "A".repeat(43) + ((String) rZero.get("sig")).substring(43));
		Map<String, Object> der = new LinkedHashMap<>(JSON.readValue(terminal.checkIn(5, booking), Map.class));
		der.put("sig", Base64Url.encode(EcdsaSignatures.rawToDer(Base64Url.decode((String) der.get("sig")))));

		upload(courier, impostor.checkIn(1, booking), JSON.writeValueAsString(tampered),
				JSON.writeValueAsString(rZero), JSON.writeValueAsString(der))
			.andExpect(results("reason", List.of("INVALID_SIGNATURE", "INVALID_SIGNATURE",
					"INVALID_SIGNATURE", "INVALID_SIGNATURE")))
			.andExpect(jsonPath("$.terminalUpdates").isEmpty());
		assertThat(receiptCount()).isZero();
		assertThat(audit("RECEIPT_REJECTED")).hasSize(4);
	}

	@Test
	void invalidReceipts() throws Exception {
		Map<String, Object> missingField = new LinkedHashMap<>(JSON.readValue(terminal.checkIn(1, booking), Map.class));
		missingField.remove("dkid");
		long otherResource = data.resource("Room", null, "FIXED", "0.00", "ACTIVE", "B");
		TestTerminal wrongRid = new TestTerminal(terminal.id, otherResource, terminal.keys);

		String body = upload(courier, JSON.writeValueAsString(missingField), wrongRid.checkIn(2, booking),
				terminal.checkIn(3, booking + 1000), "[1, 2]", "{\"tid\": \"x\", \"en\": 4}")
			.andExpect(status().isOk())
			.andExpect(results("status", List.of("REJECTED", "REJECTED", "REJECTED", "REJECTED",
					"REJECTED")))
			.andExpect(results("reason", List.of("INVALID_RECEIPT", "INVALID_RECEIPT",
					"INVALID_RECEIPT", "INVALID_RECEIPT", "INVALID_RECEIPT")))
			.andExpect(jsonPath("$.results[0].tid").value(terminal.id))
			.andExpect(jsonPath("$.results[0].en").value(1))
			// no valid tid / en to echo
			.andExpect(jsonPath("$.results[3].tid").doesNotExist())
			.andExpect(jsonPath("$.results[4].tid").doesNotExist())
			.andExpect(jsonPath("$.results[4].en").value(4))
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).isEmpty();
		assertThat(receiptCount()).isZero();
		assertThat(audit("RECEIPT_REJECTED")).hasSize(5)
			.allSatisfy(e -> assertThat(e.get("outcome")).isEqualTo("SECURITY"));
	}

	@Test
	void auditDetailsNeverContainTheReceiptOrItsSignature() throws Exception {
		String receipt = new TestTerminal(terminal.id, locker, P256.generateKeyPair()).checkIn(1, booking);

		upload(courier, receipt);

		String details = (String) audit("RECEIPT_REJECTED").getFirst().get("details");
		assertThat(JSON.readTree(details).propertyNames()).containsExactlyInAnyOrder("tid", "en", "reason");
		assertThat(details).doesNotContain((String) JSON.readValue(receipt, Map.class).get("sig"));
	}

	// --- acknowledgements ---

	@Test
	void gapsAreNeverAcknowledged() throws Exception {
		String first = upload(courier, terminal.checkIn(1, booking), terminal.checkOut(3, booking))
			.andReturn().getResponse().getContentAsString();
		assertThat(updates(first)).containsExactly(Map.of("tid", terminal.id, "ack", 1L));

		// a rejected event 2 does not fill the gap, and only rejected receipts get no update
		TestTerminal impostor = new TestTerminal(terminal.id, locker, P256.generateKeyPair());
		String rejected = upload(courier, impostor.checkIn(2, booking)).andReturn().getResponse().getContentAsString();
		assertThat(updates(rejected)).isEmpty();
		assertThat(terminalAckFromTicketSource()).isEqualTo(1);

		String filled = upload(otherCourier, terminal.checkIn(2, booking))
			.andReturn().getResponse().getContentAsString();
		assertThat(updates(filled)).containsExactly(Map.of("tid", terminal.id, "ack", 3L));
	}

	@Test
	void theOrderOfTheReceiptsDoesNotMatter() throws Exception {
		String body = upload(courier, terminal.checkOut(3, booking), terminal.checkIn(1, booking),
				terminal.autoEnd(2, booking))
			.andExpect(results("en", List.of(3, 1, 2)))
			.andExpect(results("status", List.of("ACCEPTED", "ACCEPTED", "ACCEPTED")))
			.andReturn().getResponse().getContentAsString();
		assertThat(updates(body)).containsExactly(Map.of("tid", terminal.id, "ack", 3L));

		// the same events of a second terminal in reverse order, one request each
		long room = data.resource("Room", null, "FIXED", "0.00", "ACTIVE", "B");
		long roomBooking = data.booking(courier, room, START, END, "CHECKED_IN");
		TestTerminal second = TestTerminal.register(data, room, "ACTIVE");
		List<String> acks = new ArrayList<>();
		for (String receipt : List.of(second.autoEnd(3, roomBooking), second.checkOut(2, roomBooking),
				second.checkIn(1, roomBooking))) {
			acks.add(updates(upload(courier, receipt).andReturn().getResponse().getContentAsString()).getFirst()
				.get("ack").toString());
		}
		assertThat(acks).containsExactly("0", "0", "3");
	}

	@Test
	void oneUpdatePerTerminalInOrderOfFirstAppearance() throws Exception {
		long room = data.resource("Room", null, "FIXED", "0.00", "ACTIVE", "B");
		long roomBooking = data.booking(courier, room, START, END, "CHECKED_IN");
		TestTerminal second = TestTerminal.register(data, room, "ACTIVE");
		long removedResource = data.resource("Old", null, "FIXED", "0.00", "ACTIVE", "C");
		TestTerminal removed = TestTerminal.register(data, removedResource, "REMOVED");

		String body = upload(courier, second.checkIn(1, roomBooking), terminal.checkIn(1, booking),
				removed.checkIn(1, booking), second.checkOut(2, roomBooking), terminal.checkOut(2, booking))
			.andReturn().getResponse().getContentAsString();

		assertThat(updates(body)).containsExactly(Map.of("tid", second.id, "ack", 2L),
				Map.of("tid", terminal.id, "ack", 2L));
	}

	// --- request limits ---

	@Test
	void oneToTwentyReceiptsPerRequest() throws Exception {
		send(courier, "{\"receipts\": []}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		send(courier, "{}").andExpect(status().isBadRequest());
		send(courier, "{\"receipts\": null}").andExpect(status().isBadRequest());
		send(courier, "not json").andExpect(status().isBadRequest());

		String[] twentyOne = new String[21];
		for (int i = 0; i < twentyOne.length; i++) {
			twentyOne[i] = terminal.checkIn(i + 1, booking);
		}
		upload(courier, twentyOne).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		assertThat(receiptCount()).isZero();

		upload(courier, Arrays.copyOf(twentyOne, 20)).andExpect(status().isOk())
			.andExpect(jsonPath("$.results.length()").value(20));
		assertThat(receiptCount()).isEqualTo(20);
	}

	@Test
	void requiresAuthenticationButAnyRole() throws Exception {
		mvc.perform(post("/terminal-receipts").contentType(MediaType.APPLICATION_JSON)
			.content(body(terminal.checkIn(1, booking)))).andExpect(status().isUnauthorized());

		long admin = data.user("admin", "ADMIN");
		mvc.perform(post("/terminal-receipts").contentType(MediaType.APPLICATION_JSON)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin)))
			.content(body(terminal.checkIn(1, booking))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.results[0].status").value("ACCEPTED"));
	}

	@Test
	void thirtyRequestsPerMinuteAndUser() throws Exception {
		String receipt = terminal.checkIn(1, booking);
		for (int i = 0; i < 30; i++) {
			upload(courier, receipt).andExpect(status().isOk());
		}

		upload(courier, receipt).andExpect(status().isTooManyRequests())
			.andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"));
		// invalid requests count too, and do not reach the validation
		send(courier, "{\"receipts\": []}").andExpect(status().isTooManyRequests());
		// other users are not affected
		upload(otherCourier, receipt).andExpect(status().isOk());

		clock.set(NOW.plus(Duration.ofMinutes(1)).plusSeconds(1));
		upload(courier, receipt).andExpect(status().isOk())
			.andExpect(jsonPath("$.results[0].status").value("DUPLICATE"));
	}

	// --- shared test vectors (tools/ble-ref/ble-test-vectors.json) ---

	@Test
	void testVectorReceiptsAreAcceptedEndToEnd() throws Exception {
		JsonNode vectors = JSON.readTree(Path.of("..", "tools", "ble-ref", "ble-test-vectors.json").toFile());
		JsonNode receipt = vectors.get("receipt");
		long tid = vectors.at("/keys/terminal/tid").longValue();
		long rid = receipt.at("/json/rid").longValue();
		long bid = receipt.at("/json/bid").longValue();
		jdbc.update("INSERT INTO resource (id, name, price_per_hour, status, type) VALUES (?, 'Vector', 0, 'ACTIVE', 'MOBILE')",
				rid);
		jdbc.update("INSERT INTO terminal (id, resource_id, public_key, status) VALUES (?, ?, ?, 'ACTIVE')", tid, rid,
				vectors.at("/keys/terminal/public_b64u").stringValue());
		jdbc.update("""
				INSERT INTO booking (id, user_id, resource_id, start_time, end_time, status, locked_price)
				VALUES (?, ?, ?, NOW(), NOW() + INTERVAL '1 hour', 'BOOKED', 0)""", bid, courier, rid);
		for (String table : List.of("resource", "terminal", "booking")) {
			jdbc.queryForObject("SELECT setval(pg_get_serial_sequence(?, 'id'), GREATEST(nextval(pg_get_serial_sequence(?, 'id')), 10000))",
					Long.class, table, table);
		}

		String body = upload(courier, receipt.get("json").toString(), receipt.at("/variants/0/json").toString(),
				receipt.at("/variants/1/json").toString())
			.andExpect(results("status", List.of("ACCEPTED", "ACCEPTED", "ACCEPTED")))
			.andReturn().getResponse().getContentAsString();
		assertThat(updates(body)).containsExactly(Map.of("tid", tid, "ack", 3L));

		upload(otherCourier, receipt.at("/high_s_variant/json").toString())
			.andExpect(jsonPath("$.results[0].status").value("DUPLICATE"));

		List<String> negatives = new ArrayList<>();
		for (JsonNode negative : vectors.get("negative")) {
			if ("receipt".equals(negative.get("kind").stringValue())) {
				// en 1 is stored, so use an unused one: the signature must fail before the duplicate check
				Map<String, Object> json = new LinkedHashMap<>(JSON.readValue(negative.get("receipt").toString(), Map.class));
				json.put("en", ((Number) json.get("en")).longValue() + 100);
				negatives.add(JSON.writeValueAsString(json));
			}
		}
		upload(otherCourier, negatives.toArray(String[]::new))
			.andExpect(results("reason", negatives.stream().map(n -> "INVALID_SIGNATURE").toList()));
	}

	// --- helpers ---

	/** One field of all results, in upload order. */
	private static ResultMatcher results(String field, List<?> expected) {
		return result -> assertThat((List<Object>) JsonPath.read(result.getResponse().getContentAsString(),
				"$.results[*]." + field))
			.as("results[*].%s", field)
			.containsExactlyElementsOf((List<Object>) expected);
	}

	/** {@code ack} that a ticket would carry now (the same TerminalAckSource as the upload). */
	private long terminalAckFromTicketSource() {
		return context.getBean(TerminalAckSource.class).ackFor(terminal.id);
	}

	private void assertRejectionAudited(long actor, String reason) throws Exception {
		List<Map<String, Object>> entries = audit("RECEIPT_REJECTED");
		assertThat(entries).hasSize(1);
		Map<String, Object> entry = entries.getFirst();
		assertThat(entry.get("outcome")).isEqualTo("SECURITY");
		assertThat(entry.get("actor_user_id")).isEqualTo(actor);
		assertThat(JSON.readTree((String) entry.get("details")).get("reason").stringValue()).isEqualTo(reason);
	}

	private List<Map<String, Object>> audit(String action) {
		return jdbc.queryForList("""
				SELECT actor_user_id, target_entity, target_id, outcome, details::text AS details
				FROM audit_log WHERE action = ? ORDER BY id""", action);
	}

	private int receiptCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM receipt", Integer.class);
	}

	/** Terminal updates of a response, verified with the test-vector backend key, as {tid, ack}. */
	private List<Map<String, Object>> updates(String responseBody) throws Exception {
		List<String> jws = JsonPath.read(responseBody, "$.terminalUpdates");
		List<Map<String, Object>> updates = new ArrayList<>();
		for (String update : jws) {
			JWTClaimsSet claims = testVectorKey.verify(update, TerminalUpdateSigningService.TYP);
			assertThat(claims.getIssueTime().toInstant()).isEqualTo(clock.instant());
			updates.add(Map.of("tid", claims.getLongClaim("tid"), "ack", claims.getLongClaim("ack")));
		}
		return updates;
	}

	private ResultActions upload(long userId, String... receipts) throws Exception {
		return send(userId, body(receipts));
	}

	private static String body(String... receipts) {
		return "{\"receipts\": [" + String.join(",", receipts) + "]}";
	}

	private ResultActions send(long userId, String body) throws Exception {
		return mvc.perform(post("/terminal-receipts")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(userId)))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	/** A terminal that signs receipts with its own identity key, as the firmware does (§4, §9.6). */
	record TestTerminal(long id, long resourceId, KeyPair keys) {

		static final String DKID = "6eKELOPC1xF8xKNJWprDIQ";
		private static final long TS = NOW.getEpochSecond();

		static TestTerminal register(TestData data, long resourceId, String status) {
			KeyPair keys = P256.generateKeyPair();
			long id = data.terminal(resourceId, P256.encodePublicKeyB64u((ECPublicKey) keys.getPublic()), status);
			return new TestTerminal(id, resourceId, keys);
		}

		String checkIn(long en, long bid) {
			return receipt(en, UUID.randomUUID().toString(), "CHECK_IN", bid, UUID.randomUUID().toString());
		}

		String checkOut(long en, long bid) {
			return receipt(en, UUID.randomUUID().toString(), "CHECK_OUT", bid, "-");
		}

		String autoEnd(long en, long bid) {
			return receipt(en, "-", "AUTO_END", bid, "-");
		}

		private String receipt(long en, String op, String act, long bid, String jti) {
			Map<String, Object> json = new LinkedHashMap<>();
			json.put("v", 1);
			json.put("tid", id);
			json.put("rid", resourceId);
			json.put("en", en);
			json.put("op", op);
			json.put("act", act);
			json.put("bid", bid);
			json.put("dkid", DKID);
			json.put("jti", jti);
			json.put("ts", TS + en);
			json.put("tq", "T");
			String signingString = String.join("|", "BLEBK1", "RCPT", Long.toString(id), Long.toString(resourceId),
					Long.toString(en), op, act, Long.toString(bid), DKID, jti, Long.toString(TS + en), "T");
			json.put("sig", sign(signingString));
			return JSON.writeValueAsString(json);
		}

		private String sign(String signingString) {
			try {
				Signature signer = Signature.getInstance("SHA256withECDSA");
				signer.initSign((ECPrivateKey) keys.getPrivate());
				signer.update(signingString.getBytes(StandardCharsets.UTF_8));
				return Base64Url.encode(EcdsaSignatures.derToRaw(signer.sign()));
			}
			catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}

		/** The other valid encoding of the same signature: s replaced by n − s. */
		static String highS(String sig) {
			byte[] raw = Base64Url.decode(sig);
			BigInteger s = new BigInteger(1, Arrays.copyOfRange(raw, 32, 64));
			byte[] flipped = P256.order().subtract(s).toByteArray();
			byte[] out = Arrays.copyOf(raw, 64);
			Arrays.fill(out, 32, 64, (byte) 0);
			int length = Math.min(flipped.length, 32);
			System.arraycopy(flipped, flipped.length - length, out, 64 - length, length);
			return Base64Url.encode(out);
		}

	}

}
