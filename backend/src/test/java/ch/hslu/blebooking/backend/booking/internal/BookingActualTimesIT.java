package ch.hslu.blebooking.backend.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;

/**
 * actualStart, actualEnd and endReason in GET /bookings and GET /bookings/{id} (docs/api/ble-protocol.md §14): null
 * for a new booking, set by the receipts (§13.2) and by the MISSING_CHECKOUT job (§13.3), in the booking zone like
 * start and end.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
class BookingActualTimesIT {

	/** 1 March 2027 in Europe/Zurich is CET, UTC+01:00. */
	private static final Instant START = Instant.parse("2027-03-01T09:00:00Z");
	private static final Instant END = START.plus(Duration.ofHours(1));
	private static final Instant CHECK_IN_TS = Instant.parse("2027-03-01T09:02:30Z");
	private static final Instant CHECK_OUT_TS = Instant.parse("2027-03-01T09:48:00Z");
	private static final String OWNER_KEY = "AAAAAAAAAAAAAAAAAAAAAA";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private ReceiptLedger ledger;

	@Autowired
	private BookingExpiryJob expiryJob;

	@Autowired
	private MutableClock clock;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private long owner;
	private long locker;
	private long terminal;
	private long booking;
	private long nextEventNumber;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		clock.set(START.minus(Duration.ofHours(1)));
		owner = data.user("owner", "STUDENT");
		data.device(owner, BleTestKeys.randomPublicKeyB64u(), OWNER_KEY, false);
		locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		terminal = data.terminal(locker, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		booking = data.booking(owner, locker, START, END, "BOOKED");
		nextEventNumber = 1;
	}

	@Test
	void nullForANewBooking() throws Exception {
		for (Map<String, Object> json : List.of(detail(), fromList())) {
			assertThat(json).containsEntry("actualStart", null)
				.containsEntry("actualEnd", null)
				.containsEntry("endReason", null);
			// the existing fields are unchanged
			assertThat(json).containsEntry("start", "2027-03-01T10:00:00+01:00")
				.containsEntry("end", "2027-03-01T11:00:00+01:00")
				.containsEntry("status", "BOOKED");
		}
	}

	@Test
	void setByCheckInAndCheckOutReceipts() throws Exception {
		ledger.record(receipt(ReceiptType.CHECK_IN, CHECK_IN_TS), owner);

		for (Map<String, Object> json : List.of(detail(), fromList())) {
			assertThat(json).containsEntry("status", "CHECKED_IN")
				.containsEntry("actualStart", "2027-03-01T10:02:30+01:00")
				.containsEntry("actualEnd", null)
				.containsEntry("endReason", null);
		}

		ledger.record(receipt(ReceiptType.CHECK_OUT, CHECK_OUT_TS), owner);

		for (Map<String, Object> json : List.of(detail(), fromList())) {
			assertThat(json).containsEntry("status", "COMPLETED")
				.containsEntry("actualStart", "2027-03-01T10:02:30+01:00")
				.containsEntry("actualEnd", "2027-03-01T10:48:00+01:00")
				.containsEntry("endReason", "CHECK_OUT");
		}
	}

	@Test
	void setByTheMissingCheckoutJob() throws Exception {
		ledger.record(receipt(ReceiptType.CHECK_IN, CHECK_IN_TS), owner);
		clock.set(END.plus(Duration.ofHours(24)).plusSeconds(1));

		assertThat(expiryJob.run()).isEqualTo(1);

		for (Map<String, Object> json : List.of(detail(), fromList())) {
			assertThat(json).containsEntry("status", "COMPLETED")
				.containsEntry("actualStart", "2027-03-01T10:02:30+01:00")
				.containsEntry("actualEnd", "2027-03-01T11:00:00+01:00")
				.containsEntry("endReason", "MISSING_CHECKOUT");
		}
	}

	@Test
	void autoEndIsShownAsSuch() throws Exception {
		ledger.record(receipt(ReceiptType.CHECK_IN, CHECK_IN_TS), owner);
		ledger.record(receipt(ReceiptType.AUTO_END, CHECK_OUT_TS), owner);

		assertThat(detail()).containsEntry("endReason", "AUTO_END")
			.containsEntry("actualEnd", "2027-03-01T10:48:00+01:00");
	}

	/** GET /bookings/{id} as a map, so a key with the value null is visible. */
	private Map<String, Object> detail() throws Exception {
		return JSON.readValue(fetch("/bookings/" + booking), HashMap.class);
	}

	/** The booking's entry in GET /bookings?scope=all. */
	private Map<String, Object> fromList() throws Exception {
		List<Map<String, Object>> all = JSON.readValue(fetch("/bookings?scope=all"), List.class);
		return all.stream()
			.filter(b -> ((Number) b.get("id")).longValue() == booking)
			.findFirst()
			.orElseThrow();
	}

	private String fetch(String path) throws Exception {
		return mvc.perform(get(path)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(owner))))
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
	}

	private TerminalReceipt receipt(ReceiptType type, Instant ts) {
		UUID op = type == ReceiptType.AUTO_END ? null : UUID.randomUUID();
		UUID jti = type == ReceiptType.CHECK_IN ? UUID.randomUUID() : null;
		return new TerminalReceipt(terminal, nextEventNumber++, type, op, jti, booking, OWNER_KEY, ts,
				TimeQuality.TRUSTED, "A".repeat(86), "{}");
	}

}
