package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.EventPublications;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * POST /admin/bookings/{id}/cancel (#225): ADMIN only, the same rules as the owner's DELETE /bookings/{id} (status,
 * change window start − 10 min, idempotent), the BookingCancelled event for the owner's mail and the audit entry
 * BOOKING_CANCELLED_BY_ADMIN. The application clock is a {@link MutableClock}. No @Transactional, so real commits and
 * row locks are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@RecordApplicationEvents
class AdminBookingCancelIT {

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
	private EventPublications publications;
	private ExecutorService executor;

	private long admin;
	private long owner;
	private long room;
	/** The owner's, BOOKED, 12:00-13:00. */
	private long booking;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		publications = new EventPublications(jdbc);
		publications.awaitSettled();
		data.deleteAll();
		clock.set(NOW);
		executor = Executors.newFixedThreadPool(2);

		admin = data.user("admin", "ADMIN");
		owner = data.user("owner", "STUDENT");
		room = data.resource("Room", null, "FIXED", "10.00", "ACTIVE", null);
		booking = data.booking(owner, room, at("12:00"), at("13:00"), "BOOKED");
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	// --- authorization ---

	@Test
	void onlyAdminsMayCancel() throws Exception {
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			cancel(owner, role, booking)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		}
		mvc.perform(post("/admin/bookings/{id}/cancel", booking)).andExpect(status().isUnauthorized());
		assertThat(data.bookingStatus(booking)).isEqualTo("BOOKED");
		assertThat(events.stream(BookingCancelled.class)).isEmpty();
	}

	// --- success ---

	@Test
	void adminCancelsSomeoneElsesBookingPublishesTheEventAndAudits() throws Exception {
		adminCancel(booking).andExpect(status().isNoContent());

		assertThat(data.bookingStatus(booking)).isEqualTo("CANCELLED");
		assertThat(events.stream(BookingCancelled.class)).containsExactly(new BookingCancelled(booking));

		List<Map<String, Object>> audit = jdbc.queryForList("""
				SELECT actor_user_id, target_entity, target_id, outcome, details::text AS details
				FROM audit_log WHERE action = 'BOOKING_CANCELLED_BY_ADMIN'
				""");
		assertThat(audit).hasSize(1);
		Map<String, Object> entry = audit.getFirst();
		assertThat(((Number) entry.get("actor_user_id")).longValue()).isEqualTo(admin);
		assertThat(entry.get("target_entity")).isEqualTo("BOOKING");
		assertThat(((Number) entry.get("target_id")).longValue()).isEqualTo(booking);
		assertThat(entry.get("outcome")).isEqualTo("SUCCESS");
		String details = entry.get("details").toString();
		assertThat(((Number) JsonPath.read(details, "$.adminId")).longValue()).isEqualTo(admin);
		assertThat(((Number) JsonPath.read(details, "$.bookingId")).longValue()).isEqualTo(booking);
		assertThat(((Number) JsonPath.read(details, "$.ownerId")).longValue()).isEqualTo(owner);
	}

	@Test
	void repeatedCancellationChangesNothingPublishesAndAuditsNothingMore() throws Exception {
		adminCancel(booking).andExpect(status().isNoContent());
		adminCancel(booking).andExpect(status().isNoContent());
		// also after the owner cancelled it
		long second = data.booking(owner, room, at("14:00"), at("15:00"), "BOOKED");
		ownerCancel(second).andExpect(status().isNoContent());
		adminCancel(second).andExpect(status().isNoContent());

		assertThat(events.stream(BookingCancelled.class))
			.containsExactly(new BookingCancelled(booking), new BookingCancelled(second));
		assertThat(adminAuditCount()).isEqualTo(1);
	}

	@Test
	void unknownBookingIsNotFound() throws Exception {
		adminCancel(booking + 1000)
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	// --- status and change window ---

	@Test
	void onlyBookedBookingsCanBeCancelled() throws Exception {
		for (String status : new String[] { "CHECKED_IN", "COMPLETED", "NO_SHOW" }) {
			jdbc.update("UPDATE booking SET status = ? WHERE id = ?", status, booking);
			adminCancel(booking)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("INVALID_STATUS"));
			assertThat(data.bookingStatus(booking)).isEqualTo(status);
		}
		assertThat(events.stream(BookingCancelled.class)).isEmpty();
		assertThat(adminAuditCount()).isZero();
	}

	@Test
	void changeWindowClosesExactlyTenMinutesBeforeTheStart() throws Exception {
		long second = data.booking(owner, room, at("14:00"), at("15:00"), "BOOKED");

		clock.set(at("11:50"));
		adminCancel(booking)
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CHANGE_WINDOW_CLOSED"));
		assertThat(data.bookingStatus(booking)).isEqualTo("BOOKED");

		clock.set(at("13:50").minusSeconds(1));
		adminCancel(second).andExpect(status().isNoContent());
		assertThat(events.stream(BookingCancelled.class)).containsExactly(new BookingCancelled(second));
	}

	// --- concurrency ---

	@Test
	void concurrentCancellationsPublishExactlyOneEvent() throws Exception {
		jdbc.update("DELETE FROM booking");
		for (int round = 0; round < ROUNDS; round++) {
			LocalTime start = LocalTime.of(11, 0).plusHours(round);
			long id = data.booking(owner, room, at(start), at(start.plusMinutes(30)), "BOOKED");
			boolean twoAdmins = round % 2 == 0;

			// two admins, and an admin racing the owner
			List<Integer> statuses = concurrently(
					() -> adminCancel(id).andReturn().getResponse().getStatus(),
					() -> (twoAdmins ? adminCancel(id) : ownerCancel(id)).andReturn().getResponse().getStatus());

			assertThat(statuses).as("round %d", round).containsExactly(204, 204);
			assertThat(data.bookingStatus(id)).isEqualTo("CANCELLED");
			Integer published = jdbc.queryForObject("""
					SELECT COUNT(*) FROM event_publication
					WHERE event_type LIKE '%BookingCancelled' AND serialized_event = ?
					""", Integer.class, "{\"bookingId\":" + id + "}");
			assertThat(published).as("round %d", round).isEqualTo(1);
		}
		assertThat(adminAuditCount()).isBetween(ROUNDS / 2, ROUNDS);
	}

	// --- helpers ---

	private List<Integer> concurrently(Callable<Integer> a, Callable<Integer> b) throws Exception {
		CyclicBarrier barrier = new CyclicBarrier(2);
		List<Future<Integer>> futures = new ArrayList<>();
		for (Callable<Integer> task : List.of(a, b)) {
			futures.add(executor.submit(() -> {
				barrier.await(10, TimeUnit.SECONDS);
				return task.call();
			}));
		}
		List<Integer> result = new ArrayList<>();
		for (Future<Integer> future : futures) {
			result.add(future.get(30, TimeUnit.SECONDS));
		}
		return result;
	}

	private int adminAuditCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'BOOKING_CANCELLED_BY_ADMIN'",
				Integer.class);
	}

	private ResultActions adminCancel(long bookingId) throws Exception {
		return cancel(admin, "ADMIN", bookingId);
	}

	private ResultActions cancel(long userId, String role, long bookingId) throws Exception {
		return mvc.perform(post("/admin/bookings/{id}/cancel", bookingId).header(HttpHeaders.AUTHORIZATION,
				bearer(userId, role)));
	}

	private ResultActions ownerCancel(long bookingId) throws Exception {
		return mvc.perform(delete("/bookings/{id}", bookingId).header(HttpHeaders.AUTHORIZATION,
				bearer(owner, "STUDENT")));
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

}
