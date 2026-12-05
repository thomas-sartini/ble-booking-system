package ch.hslu.blebooking.backend.booking;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * GET /admin/bookings (FR-04.05): bookings of all users with their owner, filters, paging, ADMIN only. Users still
 * see only their own bookings under /bookings. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AdminBookingsIT {

	/** Monday 2027-03-01 09:00 UTC = 10:00 in Zurich. */
	private static final Instant T0 = Instant.parse("2027-03-01T09:00:00Z");

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private String adminAuth;
	private long alice;
	private long bob;
	private long bike;
	private long room;
	private long b1;
	private long b2;
	private long b3;
	private long b4;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		long admin = data.user("admin", "ADMIN");
		alice = data.user("alice", "STUDENT");
		bob = data.user("bob", "STAFF");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));
		bike = data.resource("Cargo Bike", null, "MOBILE", "5.00", "ACTIVE", "Shed A");
		room = data.resource("Room", null, "FIXED", "0.00", "INACTIVE", null);

		b1 = data.booking(alice, bike, T0, T0.plus(hours(1)), "COMPLETED");
		jdbc.update("UPDATE booking SET actual_start = ?, actual_end = ?, end_reason = 'CHECK_OUT' WHERE id = ?",
				T0.plusSeconds(120).atOffset(ZoneOffset.UTC), T0.plusSeconds(3000).atOffset(ZoneOffset.UTC), b1);
		b2 = data.booking(bob, room, T0.plus(hours(2)), T0.plus(hours(3)), "CANCELLED");
		b3 = data.booking(alice, room, T0.plus(hours(24)), T0.plus(hours(26)), "BOOKED");
		b4 = data.booking(bob, bike, T0.plus(hours(48)), T0.plus(hours(49)), "BOOKED");
	}

	@Test
	void listsBookingsOfAllUsersLatestStartFirst() throws Exception {
		list().andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.page").value(0))
			.andExpect(jsonPath("$.size").value(20))
			.andExpect(jsonPath("$.items[*].id", contains((int) b4, (int) b3, (int) b2, (int) b1)))
			.andExpect(jsonPath("$.items[3].owner.id").value(alice))
			.andExpect(jsonPath("$.items[3].owner.username").value("alice"))
			.andExpect(jsonPath("$.items[3].owner.email").value("alice@test.com"))
			.andExpect(jsonPath("$.items[3].resource.id").value(bike))
			.andExpect(jsonPath("$.items[3].resource.name").value("Cargo Bike"))
			.andExpect(jsonPath("$.items[3].resource.type").value("MOBILE"))
			.andExpect(jsonPath("$.items[3].start").value("2027-03-01T10:00:00+01:00"))
			.andExpect(jsonPath("$.items[3].end").value("2027-03-01T11:00:00+01:00"))
			.andExpect(jsonPath("$.items[3].status").value("COMPLETED"))
			.andExpect(jsonPath("$.items[3].price").value("0.00"))
			.andExpect(jsonPath("$.items[3].actualStart").value("2027-03-01T10:02:00+01:00"))
			.andExpect(jsonPath("$.items[3].actualEnd").value("2027-03-01T10:50:00+01:00"))
			.andExpect(jsonPath("$.items[3].endReason").value("CHECK_OUT"))
			.andExpect(jsonPath("$.items[0].actualStart").value(nullValue()))
			.andExpect(jsonPath("$.items[0].endReason").value(nullValue()))
			// the resource of a booking is shown even when it is INACTIVE
			.andExpect(jsonPath("$.items[1].resource.name").value("Room"))
			.andExpect(jsonPath("$.items[2].owner.username").value("bob"));
	}

	@Test
	void filtersByStatusAndResource() throws Exception {
		list("status", "BOOKED").andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.items[*].id", contains((int) b4, (int) b3)));
		list("resourceId", String.valueOf(room)).andExpect(jsonPath("$.items[*].id", contains((int) b3, (int) b2)));
		list("status", "BOOKED", "resourceId", String.valueOf(bike))
			.andExpect(jsonPath("$.items[*].id", contains((int) b4)));
		list("status", "NO_SHOW").andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void filtersByTimeRangeIncludingBookingsThatOverlapIt() throws Exception {
		// [10:30, 12:30) Zurich: b1 (10:00-11:00) overlaps, b2 (12:00-13:00) overlaps
		list("from", "2027-03-01T10:30:00+01:00", "to", "2027-03-01T12:30:00+01:00")
			.andExpect(jsonPath("$.items[*].id", contains((int) b2, (int) b1)));
		// adjacent bounds do not overlap: b1 ends at 11:00, b2 starts at 12:00
		list("from", "2027-03-01T11:00:00+01:00", "to", "2027-03-01T12:00:00+01:00")
			.andExpect(jsonPath("$.total").value(0));
		list("from", "2027-03-02T00:00:00+01:00").andExpect(jsonPath("$.items[*].id", contains((int) b4, (int) b3)));
		list("to", "2027-03-02T00:00:00+01:00").andExpect(jsonPath("$.items[*].id", contains((int) b2, (int) b1)));
	}

	@Test
	void pagesThroughTheBookings() throws Exception {
		list("size", "2").andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.items[*].id", contains((int) b4, (int) b3)));
		list("size", "2", "page", "1").andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.items[*].id", contains((int) b2, (int) b1)));
		list("size", "2", "page", "5").andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.items", hasSize(0)));
	}

	@Test
	void rejectsInvalidParameters() throws Exception {
		String[][] invalid = { { "size", "101" }, { "size", "0" }, { "page", "-1" }, { "status", "LOST" },
				{ "resourceId", "x" }, { "to", "tomorrow" },
				{ "from", "2027-03-02T00:00:00Z", "to", "2027-03-01T00:00:00Z" } };
		for (String[] params : invalid) {
			list(params).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		}
	}

	@Test
	void nonAdminsAreForbiddenAndStillSeeOnlyTheirOwnBookings() throws Exception {
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			String auth = "Bearer " + TestJwt.token(secret, role, String.valueOf(alice));
			mvc.perform(get("/admin/bookings").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
		mvc.perform(get("/bookings").header(HttpHeaders.AUTHORIZATION,
				"Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(alice))))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].id", contains((int) b3, (int) b1)));
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(get("/admin/bookings")).andExpect(status().isUnauthorized());
	}

	private ResultActions list(String... params) throws Exception {
		var request = get("/admin/bookings").header(HttpHeaders.AUTHORIZATION, adminAuth);
		for (int i = 0; i < params.length; i += 2) {
			request.param(params[i], params[i + 1]);
		}
		return mvc.perform(request);
	}

	private static Duration hours(long h) {
		return Duration.ofHours(h);
	}

}
