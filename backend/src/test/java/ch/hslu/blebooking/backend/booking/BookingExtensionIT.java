package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * PATCH /bookings/{id} (#222) and the change window shared with DELETE /bookings/{id}: a booking can be extended or
 * cancelled while it is BOOKED and now &lt; start − 10 min. Ownership, the checks reused from POST /bookings, the
 * new price, the audit entry, concurrency (exactly one winner) and the ticket's bend after an extension.
 * The application clock is a {@link MutableClock}. No @Transactional, so real commits and locks are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@RecordApplicationEvents
class BookingExtensionIT {

	private static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
	/** Monday 2027-03-01, 10:00 in Zurich. */
	private static final LocalDate DAY = LocalDate.of(2027, 3, 1);
	private static final Instant NOW = at("10:00");
	private static final int ROUNDS = 5;

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private ApplicationEvents events;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private TestData data;
	private ExecutorService executor;

	private long me;
	private long other;
	/** 10.00/h, Monday STUDENT 08:00-18:00, STAFF 18:00-20:00. */
	private long room;
	/** Mine, BOOKED, 12:00-13:00. */
	private long booking;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(NOW);
		executor = Executors.newFixedThreadPool(2);

		me = data.user("me", "STUDENT");
		other = data.user("other", "STUDENT");
		room = data.resource("Room", null, "FIXED", "10.00", "ACTIVE", "Building D");
		data.window(room, 0, "08:00", "18:00", "STUDENT");
		data.window(room, 0, "18:00", "20:00", "STAFF");
		booking = data.booking(me, room, at("12:00"), at("13:00"), "BOOKED");
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	// --- success ---

	@Test
	void extendsTheEndKeepsIdAndStartAndRecomputesThePrice() throws Exception {
		extend(me, booking, "14:30")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(booking))
			.andExpect(jsonPath("$.resource.id").value(room))
			.andExpect(jsonPath("$.start").value(iso("12:00")))
			.andExpect(jsonPath("$.end").value(iso("14:30")))
			.andExpect(jsonPath("$.status").value("BOOKED"))
			.andExpect(jsonPath("$.price").value("25.00"))
			.andExpect(jsonPath("$.cancellable").value(true));

		Map<String, Object> row = jdbc.queryForMap(
				"SELECT start_time, end_time, locked_price::text AS price FROM booking WHERE id = ?", booking);
		assertThat(((java.sql.Timestamp) row.get("start_time")).toInstant()).isEqualTo(at("12:00"));
		assertThat(((java.sql.Timestamp) row.get("end_time")).toInstant()).isEqualTo(at("14:30"));
		assertThat(row.get("price")).isEqualTo("25.00");
		assertThat(data.bookingCount()).isEqualTo(1);

		getBooking(me, booking).andExpect(jsonPath("$.end").value(iso("14:30")));
	}

	@Test
	void extensionIsAudited() throws Exception {
		extend(me, booking, "13:30").andExpect(status().isOk());

		List<Map<String, Object>> audit = jdbc.queryForList(
				"SELECT actor_user_id, target_entity, target_id, outcome, details::text AS details FROM audit_log WHERE action = 'BOOKING_EXTENDED'");
		assertThat(audit).hasSize(1);
		Map<String, Object> entry = audit.getFirst();
		assertThat(((Number) entry.get("actor_user_id")).longValue()).isEqualTo(me);
		assertThat(entry.get("target_entity")).isEqualTo("BOOKING");
		assertThat(((Number) entry.get("target_id")).longValue()).isEqualTo(booking);
		assertThat(entry.get("outcome")).isEqualTo("SUCCESS");
		String details = entry.get("details").toString();
		assertThat((String) JsonPath.read(details, "$.oldEnd")).isEqualTo(at("13:00").toString());
		assertThat((String) JsonPath.read(details, "$.newEnd")).isEqualTo(at("13:30").toString());
		assertThat(((Number) JsonPath.read(details, "$.bookingId")).longValue()).isEqualTo(booking);
	}

	@Test
	void anyOffsetIsAccepted() throws Exception {
		mvc.perform(patch("/bookings/{id}", booking).header(HttpHeaders.AUTHORIZATION, bearer(me, "STUDENT"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"end\": \"" + at("14:00") + "\"}")) // Z
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.end").value(iso("14:00")));
	}

	@Test
	void extensionUpToTheNextBookingIsAllowed() throws Exception {
		data.booking(other, room, at("14:00"), at("15:00"), "BOOKED");
		extend(me, booking, "14:00").andExpect(status().isOk());
	}

	@Test
	void extensionOverACancelledBookingIsAllowed() throws Exception {
		data.booking(other, room, at("13:00"), at("14:00"), "CANCELLED");
		extend(me, booking, "14:00").andExpect(status().isOk());
	}

	// --- ownership and authentication ---

	@Test
	void othersAndUnknownBookingsAreNotFound() throws Exception {
		long othersBooking = data.booking(other, room, at("15:00"), at("16:00"), "BOOKED");
		extend(me, othersBooking, "16:30")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		extend(me, booking + 1000, "16:30")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
		assertThat(endOf(othersBooking)).isEqualTo(at("16:00"));
	}

	@Test
	void adminCannotExtendSomeoneElsesBookingEither() throws Exception {
		long admin = data.user("admin", "ADMIN");
		mvc.perform(patch("/bookings/{id}", booking).header(HttpHeaders.AUTHORIZATION, bearer(admin, "ADMIN"))
				.contentType(MediaType.APPLICATION_JSON)
				.content(body("14:00")))
			.andExpect(status().isNotFound());
	}

	@Test
	void withoutTokenIs401() throws Exception {
		mvc.perform(patch("/bookings/{id}", booking).contentType(MediaType.APPLICATION_JSON).content(body("14:00")))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void inactiveAccountIsForbidden() throws Exception {
		data.userStatus(me, "DISABLED");
		extend(me, booking, "14:00")
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
	}

	// --- status and change window ---

	@Test
	void onlyBookedBookingsCanBeExtended() throws Exception {
		for (String status : new String[] { "CHECKED_IN", "COMPLETED", "NO_SHOW", "CANCELLED" }) {
			jdbc.update("UPDATE booking SET status = ? WHERE id = ?", status, booking);
			extend(me, booking, "14:00")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_STATUS"));
			assertThat(endOf(booking)).isEqualTo(at("13:00"));
		}
	}

	@Test
	void changeWindowClosesExactlyTenMinutesBeforeTheStart() throws Exception {
		// one second before start − 10 min: still open
		clock.set(at("11:50").minusSeconds(1));
		getBooking(me, booking).andExpect(jsonPath("$.cancellable").value(true));
		extend(me, booking, "13:30").andExpect(status().isOk());

		// exactly start − 10 min: closed
		clock.set(at("11:50"));
		getBooking(me, booking).andExpect(jsonPath("$.cancellable").value(false));
		extend(me, booking, "14:00")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CHANGE_WINDOW_CLOSED"));
		assertThat(endOf(booking)).isEqualTo(at("13:30"));

		// and later, also after the start
		clock.set(at("12:30"));
		extend(me, booking, "14:00").andExpect(jsonPath("$.code").value("CHANGE_WINDOW_CLOSED"));
	}

	@Test
	void userCancellationFollowsTheSameChangeWindow() throws Exception {
		long second = data.booking(me, room, at("15:00"), at("16:00"), "BOOKED");

		clock.set(at("11:50"));
		cancel(me, booking)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CHANGE_WINDOW_CLOSED"));
		assertThat(data.bookingStatus(booking)).isEqualTo("BOOKED");

		clock.set(at("14:50").minusSeconds(1));
		cancel(me, second).andExpect(status().isNoContent());
		assertThat(data.bookingStatus(second)).isEqualTo("CANCELLED");
		assertThat(events.stream(BookingCancelled.class)).containsExactly(new BookingCancelled(second));
	}

	// --- the new end ---

	@Test
	void endMustBeLaterThanTheCurrentEnd() throws Exception {
		for (String end : new String[] { "13:00", "12:30", "11:00" }) {
			extend(me, booking, end)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		assertThat(endOf(booking)).isEqualTo(at("13:00"));
	}

	@Test
	void missingEndIsValidationError() throws Exception {
		send(patch("/bookings/{id}", booking), me, "{}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		send(patch("/bookings/{id}", booking), me, "{\"start\": \"" + iso("11:00") + "\"}")
			.andExpect(status().isBadRequest());
	}

	@Test
	void endMustLieOnTheSlotGrid() throws Exception {
		extend(me, booking, "13:15")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
	}

	@Test
	void newDurationMustNotExceedTheMaximum() throws Exception {
		extend(me, booking, "16:00").andExpect(status().isOk()); // exactly 4 h
		extend(me, booking, "16:30")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
	}

	@Test
	void endMustStayInsideAWindowOfTheRole() throws Exception {
		long late = data.booking(me, room, at("17:00"), at("18:00"), "BOOKED");
		// 18:00-20:00 is a STAFF window only
		extend(me, late, "18:30")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		assertThat(endOf(late)).isEqualTo(at("18:00"));
	}

	@Test
	void inactiveResourceIsNotFound() throws Exception {
		data.resourceStatus(room, "INACTIVE");
		extend(me, booking, "14:00")
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void overlapWithAnotherBlockingBookingIsAConflict() throws Exception {
		data.booking(other, room, at("13:30"), at("14:30"), "BOOKED");
		extend(me, booking, "14:00")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("BOOKING_OVERLAP"));
		assertThat(endOf(booking)).isEqualTo(at("13:00"));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'BOOKING_EXTENDED'",
				Integer.class)).isZero();
	}

	// --- concurrency ---

	@Test
	void twoConcurrentIdenticalExtensionsExactlyOneWins() throws Exception {
		jdbc.update("DELETE FROM booking");
		for (int round = 0; round < ROUNDS; round++) {
			LocalTime start = LocalTime.of(11, 0).plusHours(round);
			long id = data.booking(other, room, at(start), at(start.plusMinutes(30)), "BOOKED");
			String end = start.plusMinutes(60).toString();

			List<MockHttpServletResponse> responses = concurrently(
					() -> extend(other, id, end).andReturn().getResponse(),
					() -> extend(other, id, end).andReturn().getResponse());

			assertThat(statuses(responses)).as("round %d", round).containsExactly(200, 400);
			assertThat(endOf(id)).isEqualTo(at(start.plusMinutes(60)));
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'BOOKING_EXTENDED'",
				Integer.class)).isEqualTo(ROUNDS);
	}

	@Test
	void extensionRacingANewBookingForTheSameSlotExactlyOneWins() throws Exception {
		jdbc.update("DELETE FROM booking");
		for (int round = 0; round < ROUNDS; round++) {
			LocalTime start = LocalTime.of(11, 0).plusHours(round);
			long id = data.booking(me, room, at(start), at(start.plusMinutes(30)), "BOOKED");
			LocalTime gap = start.plusMinutes(30);

			List<MockHttpServletResponse> responses = concurrently(
					() -> extend(me, id, gap.plusMinutes(30).toString()).andReturn().getResponse(),
					() -> send(post("/bookings"), other, "{\"resourceId\": " + room + ", \"start\": \"" + iso(gap)
							+ "\", \"end\": \"" + iso(gap.plusMinutes(30)) + "\"}").andReturn().getResponse());

			List<Integer> statuses = statuses(responses);
			assertThat(statuses).as("round %d", round).hasSize(2).contains(409);
			assertThat(statuses).as("round %d", round).containsAnyOf(200, 201);
			MockHttpServletResponse conflict = responses.stream().filter(r -> r.getStatus() == 409).findFirst()
				.orElseThrow();
			assertThat((String) JsonPath.read(conflict.getContentAsString(), "$.code")).isEqualTo("BOOKING_OVERLAP");

			Integer blocking = jdbc.queryForObject("""
					SELECT COUNT(*) FROM booking WHERE resource_id = ? AND status = 'BOOKED'
					AND tstzrange(start_time, end_time) && tstzrange(?, ?)
					""", Integer.class, room, at(gap).atOffset(java.time.ZoneOffset.UTC),
					at(gap.plusMinutes(30)).atOffset(java.time.ZoneOffset.UTC));
			assertThat(blocking).as("round %d", round).isEqualTo(1);
		}
	}

	// --- tickets after an extension ---

	@Test
	void ticketIssuedAfterAnExtensionCarriesTheNewEnd() throws Exception {
		data.terminal(room, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		String deviceKey = BleTestKeys.randomPublicKeyB64u();
		long device = data.device(me, deviceKey, P256.keyId(Base64Url.decode(deviceKey)), false);

		extend(me, booking, "14:00").andExpect(status().isOk());

		// the check-in window opens at start − 10 min
		clock.set(at("11:55"));
		String body = send(post("/bookings/{id}/tickets", booking), me, "{\"deviceId\": " + device + "}")
			.andExpect(status().isOk())
			.andReturn().getResponse().getContentAsString();
		String ticket = JsonPath.read(body, "$.ticket");
		assertThat(SignedJWT.parse(ticket).getJWTClaimsSet().getLongClaim("bend"))
			.isEqualTo(at("14:00").getEpochSecond());
	}

	// --- helpers ---

	private List<MockHttpServletResponse> concurrently(Callable<MockHttpServletResponse> a,
			Callable<MockHttpServletResponse> b) throws Exception {
		CyclicBarrier barrier = new CyclicBarrier(2);
		List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
		for (Callable<MockHttpServletResponse> task : List.of(a, b)) {
			futures.add(executor.submit(() -> {
				barrier.await(10, TimeUnit.SECONDS);
				return task.call();
			}));
		}
		List<MockHttpServletResponse> responses = new ArrayList<>();
		for (Future<MockHttpServletResponse> future : futures) {
			responses.add(future.get(30, TimeUnit.SECONDS));
		}
		return responses;
	}

	private static List<Integer> statuses(List<MockHttpServletResponse> responses) {
		return responses.stream().map(MockHttpServletResponse::getStatus).sorted().toList();
	}

	private Instant endOf(long bookingId) {
		return jdbc.queryForObject("SELECT end_time FROM booking WHERE id = ?", java.sql.Timestamp.class, bookingId)
			.toInstant();
	}

	private ResultActions extend(long userId, long bookingId, String end) throws Exception {
		return send(patch("/bookings/{id}", bookingId), userId, body(end));
	}

	private ResultActions cancel(long userId, long bookingId) throws Exception {
		return mvc.perform(delete("/bookings/{id}", bookingId).header(HttpHeaders.AUTHORIZATION,
				bearer(userId, "STUDENT")));
	}

	private ResultActions getBooking(long userId, long bookingId) throws Exception {
		return mvc.perform(get("/bookings/{id}", bookingId).header(HttpHeaders.AUTHORIZATION,
				bearer(userId, "STUDENT")));
	}

	private ResultActions send(MockHttpServletRequestBuilder request, long userId, String body) throws Exception {
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(userId, "STUDENT"))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private static String body(String end) {
		return "{\"end\": \"" + iso(end) + "\"}";
	}

	private String bearer(long userId, String role) {
		return "Bearer " + TestJwt.token(secret, role, String.valueOf(userId));
	}

	private static Instant at(String time) {
		return at(LocalTime.parse(time));
	}

	private static Instant at(LocalTime time) {
		return ZonedDateTime.of(DAY, time, ZONE).toInstant();
	}

	private static String iso(String time) {
		return iso(LocalTime.parse(time));
	}

	private static String iso(LocalTime time) {
		return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.of(DAY, time, ZONE));
	}

}
