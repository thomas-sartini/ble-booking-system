package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * Bookings and the deactivation of the same resource at the same moment (FR-03.02). Booking locks the resource row
 * FOR SHARE and checks ACTIVE, the deactivation locks it exclusively, so they run one after the other: a booking is
 * either there when the resource is deactivated and gets cancelled, or it is refused with 404. Afterwards no BOOKED
 * booking with a future start may exist on the inactive resource. Repeated with a new resource per round so the
 * result does not depend on one lucky timing. No @Transactional, so the requests run in concurrent transactions.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ResourceDeactivationConcurrencyIT {

	private static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
	private static final int ROUNDS = 10;
	private static final int BOOKERS = 4;

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private TestData data;
	private ExecutorService executor;
	private long admin;
	private long[] students;
	private LocalDate day;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		executor = Executors.newFixedThreadPool(BOOKERS + 1);
		day = LocalDate.now(ZONE).plusDays(1);
		admin = data.user("admin", "ADMIN");
		students = new long[BOOKERS];
		for (int i = 0; i < BOOKERS; i++) {
			students[i] = data.user("student" + i, "STUDENT");
		}
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	@Test
	void noFutureBookedBookingSurvivesTheDeactivation() throws Exception {
		int created = 0;
		int refused = 0;
		for (int round = 0; round < ROUNDS; round++) {
			long room = data.resource("Room " + round, null, "FIXED", "10.00", "ACTIVE", null);
			data.window(room, day.getDayOfWeek().getValue() - 1, "08:00", "18:00", "STUDENT");

			CyclicBarrier barrier = new CyclicBarrier(BOOKERS + 1);
			List<Future<MockHttpServletResponse>> bookers = new ArrayList<>();
			for (int i = 0; i < BOOKERS; i++) {
				String token = TestJwt.token(secret, "STUDENT", String.valueOf(students[i]));
				String body = booking(room, LocalTime.of(8, 0).plusMinutes(60L * i));
				bookers.add(executor.submit(call(barrier, post("/bookings"), token, body)));
			}
			String adminToken = TestJwt.token(secret, "ADMIN", String.valueOf(admin));
			Future<MockHttpServletResponse> deactivation = executor.submit(
					call(barrier, patch("/admin/resources/{id}/status", room), adminToken, "{\"status\":\"INACTIVE\"}"));

			MockHttpServletResponse result = deactivation.get(30, TimeUnit.SECONDS);
			assertThat(result.getStatus()).as("round %d", round).isEqualTo(200);
			int cancelledReported = ((Number) JsonPath.read(result.getContentAsString(), "$.cancelledBookings"))
				.intValue();
			int roundCreated = 0;
			for (Future<MockHttpServletResponse> booker : bookers) {
				int status = booker.get(30, TimeUnit.SECONDS).getStatus();
				assertThat(status).as("round %d", round).isIn(201, 404);
				roundCreated += status == 201 ? 1 : 0;
			}
			created += roundCreated;
			refused += BOOKERS - roundCreated;

			assertThat(jdbc.queryForObject("SELECT status FROM resource WHERE id = ?", String.class, room))
				.as("round %d", round).isEqualTo("INACTIVE");
			assertThat(jdbc.queryForObject("""
					SELECT COUNT(*) FROM booking
					WHERE resource_id = ? AND status = 'BOOKED' AND start_time > ?""", Integer.class, room,
					java.sql.Timestamp.from(Instant.now()))).as("round %d", round).isZero();
			// every booking that got in was cancelled, and the response counted exactly those
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE resource_id = ?", Integer.class, room))
				.as("round %d", round).isEqualTo(roundCreated);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE resource_id = ? AND status = 'CANCELLED'",
					Integer.class, room)).as("round %d", round).isEqualTo(roundCreated);
			assertThat(cancelledReported).as("round %d", round).isLessThanOrEqualTo(roundCreated);
		}
		// not an assertion of the test, only a hint in the output whether both outcomes occurred
		System.out.printf("ResourceDeactivationConcurrencyIT: %d bookings got in and were cancelled, %d were refused%n",
				created, refused);
	}

	private Callable<MockHttpServletResponse> call(CyclicBarrier barrier,
			org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String token,
			String body) {
		return () -> {
			barrier.await(10, TimeUnit.SECONDS);
			return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andReturn()
				.getResponse();
		};
	}

	private String booking(long room, LocalTime start) {
		return "{\"resourceId\": " + room + ", \"start\": \"" + iso(start) + "\", \"end\": \""
				+ iso(start.plusMinutes(30)) + "\"}";
	}

	private String iso(LocalTime time) {
		return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(ZonedDateTime.of(day, time, ZONE));
	}

}
