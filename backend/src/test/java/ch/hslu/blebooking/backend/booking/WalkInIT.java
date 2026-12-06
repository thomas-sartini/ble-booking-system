package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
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
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * POST and GET /resources/{id}/walk-in (FR-03.05): a booking from now with the same checks as POST /bookings, and
 * the normal BLE ticket afterwards. The application clock is a {@link MutableClock} set to Monday 2027-03-01 in
 * Zurich (+01:00). No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@RecordApplicationEvents
class WalkInIT {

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
	private long me;
	private long other;
	private long staff;
	/** 12.50/h. Every day: STUDENT 08:00-12:00 and 13:00-18:00, STAFF 18:00-20:00. */
	private long room;
	/** Every day STAFF 08:00-12:00 only. */
	private long lab;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		at("10:07:42");

		me = data.user("me", "STUDENT");
		other = data.user("other", "STUDENT");
		staff = data.user("staff", "STAFF");
		room = data.resource("Room", null, "FIXED", "12.50", "ACTIVE", "Building D");
		lab = data.resource("Lab", null, "FIXED", "5.00", "ACTIVE", null);
		for (int d = 0; d <= 6; d++) {
			data.window(room, d, "08:00", "12:00", "STUDENT");
			data.window(room, d, "13:00", "18:00", "STUDENT");
			data.window(room, d, "18:00", "20:00", "STAFF");
			data.window(lab, d, "08:00", "12:00", "STAFF");
		}
	}

	// --- POST: success ---

	@Test
	void createsABookingFromNowRoundedDownToTheMinute() throws Exception {
		MvcResult result = walkIn(me, "STUDENT", room, 60)
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.resource.id").value(room))
			.andExpect(jsonPath("$.start").value("2027-03-01T10:07:00+01:00"))
			.andExpect(jsonPath("$.end").value("2027-03-01T11:07:00+01:00"))
			.andExpect(jsonPath("$.status").value("BOOKED"))
			.andExpect(jsonPath("$.price").value("12.50"))
			.andExpect(jsonPath("$.currency").value("CHF"))
			.andExpect(jsonPath("$.cancellable").value(false)) // D12: the start has been reached
			.andReturn();

		long id = ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
		assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo("/bookings/" + id);
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM booking WHERE id = ?", id);
		assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(me);
		assertThat(row.get("status")).isEqualTo("BOOKED");
		assertThat(((Timestamp) row.get("start_time")).toInstant()).isEqualTo(local("10:07:00"));
		assertThat(((Timestamp) row.get("end_time")).toInstant()).isEqualTo(local("11:07:00"));
		assertThat(events.stream(BookingConfirmed.class)).containsExactly(new BookingConfirmed(id));

		// it is a normal booking of the owner
		mvc.perform(get("/bookings/{id}", id).header(HttpHeaders.AUTHORIZATION, auth(me, "STUDENT")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.start").value("2027-03-01T10:07:00+01:00"));
	}

	@Test
	void mayEndExactlyAtTheEndOfTheWindow() throws Exception {
		at("11:30:59");
		walkIn(me, "STUDENT", room, 30).andExpect(status().isCreated())
			.andExpect(jsonPath("$.end").value("2027-03-01T12:00:00+01:00"));
	}

	@Test
	void staffCanUseTheStaffWindow() throws Exception {
		at("18:00:10");
		walkIn(staff, "STAFF", room, 120).andExpect(status().isCreated())
			.andExpect(jsonPath("$.end").value("2027-03-01T20:00:00+01:00"));
	}

	@Test
	void theNormalBleTicketWorksRightAway() throws Exception {
		String terminalKey = BleTestKeys.randomPublicKeyB64u();
		data.terminal(room, terminalKey, "ACTIVE");
		String deviceKey = BleTestKeys.randomPublicKeyB64u();
		long device = data.device(me, deviceKey, P256.keyId(Base64Url.decode(deviceKey)), false);
		long id = id(walkIn(me, "STUDENT", room, 30).andExpect(status().isCreated()));

		mvc.perform(post("/bookings/{id}/tickets", id).header(HttpHeaders.AUTHORIZATION, auth(me, "STUDENT"))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":" + device + "}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.ticket").isString());
	}

	// --- POST: errors, in the order of POST /bookings ---

	@Test
	void durationMustBeOneOfTheOffered() throws Exception {
		for (String body : new String[] { "{}", "{\"durationMinutes\":null}", "{\"durationMinutes\":0}",
				"{\"durationMinutes\":45}", "{\"durationMinutes\":150}", "{\"durationMinutes\":-30}" }) {
			walkIn(me, "STUDENT", room, body).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
		mvc.perform(post("/resources/{id}/walk-in", room).header(HttpHeaders.AUTHORIZATION, auth(me, "STUDENT")))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		assertThat(data.bookingCount()).isZero();
	}

	@Test
	void disabledAccountIsForbiddenFirst() throws Exception {
		data.userStatus(me, "DISABLED");
		walkIn(me, "STUDENT", room, "{\"durationMinutes\":45}").andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		assertThat(data.bookingCount()).isZero();
	}

	@Test
	void resourceWithoutWindowForTheRoleOrUnknownIsNotFound() throws Exception {
		walkIn(me, "STUDENT", lab, 30).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		walkIn(me, "STUDENT", 999_999, 30).andExpect(status().isNotFound());
		data.resourceStatus(room, "INACTIVE");
		walkIn(me, "STUDENT", room, 30).andExpect(status().isNotFound());
		assertThat(data.bookingCount()).isZero();
	}

	@Test
	void outsideTheWindowIsRejected() throws Exception {
		at("12:30:00"); // lunch gap
		walkIn(me, "STUDENT", room, 30).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		at("07:59:59"); // before the first window
		walkIn(me, "STUDENT", room, 30).andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		at("18:15:00"); // STAFF window only
		walkIn(me, "STUDENT", room, 30).andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		assertThat(data.bookingCount()).isZero();
	}

	@Test
	void endAfterTheWindowIsRejected() throws Exception {
		at("11:31:00");
		walkIn(me, "STUDENT", room, 30).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		at("10:07:00");
		walkIn(me, "STUDENT", room, 120).andExpect(jsonPath("$.code").value("OUTSIDE_AVAILABILITY"));
		assertThat(data.bookingCount()).isZero();
	}

	@Test
	void overlapWithABookingIsRejected() throws Exception {
		data.booking(other, room, local("10:30:00"), local("11:00:00"), "BOOKED");
		walkIn(me, "STUDENT", room, 30).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("BOOKING_OVERLAP"));
		assertThat(data.bookingCount()).isEqualTo(1);
	}

	@Test
	void runningBookingOrCheckInBlocksAndCancelledDoesNot() throws Exception {
		data.booking(other, room, local("10:00:00"), local("10:30:00"), "CHECKED_IN");
		walkIn(me, "STUDENT", room, 30).andExpect(jsonPath("$.code").value("BOOKING_OVERLAP"));

		jdbc.update("UPDATE booking SET status = 'CANCELLED'");
		walkIn(me, "STUDENT", room, 30).andExpect(status().isCreated());
	}

	@Test
	void secondWalkInOnTheSameResourceIsAnOverlap() throws Exception {
		walkIn(me, "STUDENT", room, 30).andExpect(status().isCreated());
		walkIn(other, "STUDENT", room, 30).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("BOOKING_OVERLAP"));
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(post("/resources/{id}/walk-in", room).contentType(MediaType.APPLICATION_JSON)
			.content("{\"durationMinutes\":30}")).andExpect(status().isUnauthorized());
		mvc.perform(get("/resources/{id}/walk-in", room)).andExpect(status().isUnauthorized());
	}

	// --- GET options ---

	@Test
	void optionsOfAFreeResourceStopAtTheWindowEnd() throws Exception {
		options(me, "STUDENT", room).andExpect(status().isOk())
			.andExpect(jsonPath("$.start").value("2027-03-01T10:07:00+01:00"))
			.andExpect(jsonPath("$.freeUntil").value("2027-03-01T12:00:00+01:00"))
			.andExpect(jsonPath("$.durations", contains(30, 60, 90)));
	}

	@Test
	void optionsStopAtTheNextBooking() throws Exception {
		data.booking(other, room, local("11:00:00"), local("11:30:00"), "BOOKED");
		data.booking(other, room, local("10:30:00"), local("10:45:00"), "CANCELLED"); // does not block
		options(me, "STUDENT", room)
			.andExpect(jsonPath("$.freeUntil").value("2027-03-01T11:00:00+01:00"))
			.andExpect(jsonPath("$.durations", contains(30)));
	}

	@Test
	void optionsAreEmptyWhileTheResourceIsBookedOrOutsideTheWindow() throws Exception {
		data.booking(other, room, local("10:00:00"), local("10:30:00"), "BOOKED");
		options(me, "STUDENT", room)
			.andExpect(jsonPath("$.freeUntil").value(nullValue()))
			.andExpect(jsonPath("$.durations", empty()));

		at("12:10:00");
		options(me, "STUDENT", room)
			.andExpect(jsonPath("$.freeUntil").value(nullValue()))
			.andExpect(jsonPath("$.durations", empty()));

		at("11:40:00"); // free until 12:00, but no duration fits
		options(me, "STUDENT", room)
			.andExpect(jsonPath("$.freeUntil").value("2027-03-01T12:00:00+01:00"))
			.andExpect(jsonPath("$.durations", empty()));
	}

	@Test
	void optionsOfAnInvisibleResourceAreNotFound() throws Exception {
		options(me, "STUDENT", lab).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	// --- helpers ---

	/** Sets the clock to the given local time on Monday 2027-03-01 in Zurich. */
	private void at(String time) {
		clock.set(local(time));
	}

	private static Instant local(String time) {
		return OffsetDateTime.parse("2027-03-01T" + time + "+01:00").toInstant();
	}

	private ResultActions walkIn(long userId, String role, long resourceId, int minutes) throws Exception {
		return walkIn(userId, role, resourceId, "{\"durationMinutes\":" + minutes + "}");
	}

	private ResultActions walkIn(long userId, String role, long resourceId, String body) throws Exception {
		return mvc.perform(post("/resources/{id}/walk-in", resourceId)
			.header(HttpHeaders.AUTHORIZATION, auth(userId, role))
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions options(long userId, String role, long resourceId) throws Exception {
		return mvc.perform(get("/resources/{id}/walk-in", resourceId).header(HttpHeaders.AUTHORIZATION,
				auth(userId, role)));
	}

	private String auth(long userId, String role) {
		return "Bearer " + TestJwt.token(secret, role, String.valueOf(userId));
	}

	private static long id(ResultActions actions) throws Exception {
		return ((Number) JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
	}

}
