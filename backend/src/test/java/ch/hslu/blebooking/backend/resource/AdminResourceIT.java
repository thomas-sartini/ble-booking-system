package ch.hslu.blebooking.backend.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.BookingCancelled;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;

/**
 * Resource administration (FR-03.01, FR-03.02): /admin/resources CRUD without delete, validation, the status switch
 * with the cancellation of future bookings, and the audit log. The application clock is a {@link MutableClock}
 * (Monday 2027-03-01 10:00 in Zurich). No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@RecordApplicationEvents
class AdminResourceIT {

	private static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
	private static final Instant NOW = OffsetDateTime.parse("2027-03-01T10:00:00+01:00").toInstant();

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
	private long admin;
	private long student;
	private String adminAuth;
	private String studentAuth;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(NOW);
		admin = data.user("admin", "ADMIN");
		student = data.user("student", "STUDENT");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));
		studentAuth = "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(student));
	}

	// --- authorization ---

	@Test
	void nonAdminsAreForbidden() throws Exception {
		long resource = data.resource("Room", null, "FIXED", "1.00", "ACTIVE", null);
		for (String role : new String[] { "STUDENT", "STAFF" }) {
			String auth = "Bearer " + TestJwt.token(secret, role, String.valueOf(student));
			for (var request : List.of(
					get("/admin/resources"),
					get("/admin/resources/{id}", resource),
					post("/admin/resources").content(valid("New")),
					put("/admin/resources/{id}", resource).content(valid("Changed")),
					patch("/admin/resources/{id}/status", resource).content("{\"status\":\"INACTIVE\"}"))) {
				mvc.perform(request.header(HttpHeaders.AUTHORIZATION, auth).contentType(MediaType.APPLICATION_JSON))
					.andExpect(status().isForbidden())
					.andExpect(jsonPath("$.code").value("FORBIDDEN"));
			}
		}
		assertThat(count("resource")).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT name FROM resource", String.class)).isEqualTo("Room");
		assertThat(jdbc.queryForObject("SELECT status FROM resource", String.class)).isEqualTo("ACTIVE");
		assertThat(count("audit_log")).isZero();
	}

	@Test
	void unauthenticatedIsRejected() throws Exception {
		mvc.perform(get("/admin/resources")).andExpect(status().isUnauthorized());
		mvc.perform(post("/admin/resources").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized());
	}

	// --- create ---

	@Test
	void createsAnActiveResourceWithWindows() throws Exception {
		String body = """
				{"name":" Cargo Bike ","description":"Electric","type":"MOBILE","position":"Shed","pricePerHour":12.5,
				 "windows":[
				  {"dayOfWeek":"TUESDAY","start":"13:00","end":"18:00","permittedRole":"STAFF"},
				  {"dayOfWeek":"MONDAY","start":"08:00","end":"12:00","permittedRole":"STUDENT"},
				  {"dayOfWeek":"MONDAY","start":"08:00","end":"12:30","permittedRole":"STAFF"}]}""";

		ResultActions result = send(post("/admin/resources"), body)
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value("Cargo Bike"))
			.andExpect(jsonPath("$.description").value("Electric"))
			.andExpect(jsonPath("$.type").value("MOBILE"))
			.andExpect(jsonPath("$.position").value("Shed"))
			.andExpect(jsonPath("$.pricePerHour").value("12.50"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.timeZone").value("Europe/Zurich"))
			.andExpect(jsonPath("$.terminal").value(nullValue()))
			// sorted by day, start and role
			.andExpect(jsonPath("$.windows[*].dayOfWeek", contains("MONDAY", "MONDAY", "TUESDAY")))
			.andExpect(jsonPath("$.windows[*].permittedRole", contains("STAFF", "STUDENT", "STAFF")))
			.andExpect(jsonPath("$.windows[0].start").value("08:00"))
			.andExpect(jsonPath("$.windows[0].end").value("12:30"));
		long id = id(result);
		result.andExpect(header().string(HttpHeaders.LOCATION, "/admin/resources/" + id));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM resource WHERE id = ?", id);
		assertThat(row.get("status")).isEqualTo("ACTIVE");
		assertThat(row.get("price_per_hour")).hasToString("12.50");
		assertThat(jdbc.queryForList("SELECT day_of_week FROM availability WHERE resource_id = ? ORDER BY day_of_week",
				Integer.class, id)).containsExactly(0, 0, 1);

		// it shows up in the normal catalog for a student
		mvc.perform(get("/resources/{id}", id).header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(status().isOk());

		Map<String, Object> audit = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'RESOURCE_CREATED'");
		assertThat(audit.get("actor_user_id")).isEqualTo(admin);
		assertThat(audit.get("target_entity")).isEqualTo("RESOURCE");
		assertThat(audit.get("target_id")).isEqualTo(id);
		assertThat(audit.get("outcome")).isEqualTo("SUCCESS");
		assertThat(audit.get("details").toString()).contains("Cargo Bike", "12.50");
	}

	@Test
	void descriptionPositionAndWindowsAreOptional() throws Exception {
		send(post("/admin/resources"), """
				{"name":"Beamer","description":"  ","type":"FIXED","pricePerHour":0,"windows":[]}""")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.description").value(nullValue()))
			.andExpect(jsonPath("$.position").value(nullValue()))
			.andExpect(jsonPath("$.pricePerHour").value("0.00"))
			.andExpect(jsonPath("$.windows", empty()));
	}

	@Test
	void adjacentWindowsAndOverlapsOfDifferentRolesAreAllowed() throws Exception {
		send(post("/admin/resources"), request("Room", """
				{"dayOfWeek":"MONDAY","start":"08:00","end":"12:00","permittedRole":"STUDENT"},
				{"dayOfWeek":"MONDAY","start":"12:00","end":"18:00","permittedRole":"STUDENT"},
				{"dayOfWeek":"MONDAY","start":"10:00","end":"14:00","permittedRole":"STAFF"},
				{"dayOfWeek":"TUESDAY","start":"08:00","end":"12:00","permittedRole":"STUDENT"}"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.windows.length()").value(4));
	}

	// --- validation ---

	@Test
	void invalidRequestsAreRejectedWithAClearDetail() throws Exception {
		String ok = "{\"dayOfWeek\":\"MONDAY\",\"start\":\"08:00\",\"end\":\"12:00\",\"permittedRole\":\"STUDENT\"}";
		String[][] cases = {
			{ field("name", "\"\"", "MOBILE", "1", ok), "name must be between 1 and 100" },
			{ field("name", "\"   \"", "MOBILE", "1", ok), "name must be between 1 and 100" },
			{ field("name", "null", "MOBILE", "1", ok), "name must be between 1 and 100" },
			{ field("name", "\"" + "x".repeat(101) + "\"", "MOBILE", "1", ok), "name must be between 1 and 100" },
			{ field("name", "\"x\"", "BIKE", "1", ok), "type must be MOBILE or FIXED" },
			{ field("name", "\"x\"", "null", "1", ok), "type must be MOBILE or FIXED" },
			{ field("name", "\"x\"", "MOBILE", "-0.01", ok), "pricePerHour must not be negative" },
			{ field("name", "\"x\"", "MOBILE", "1.234", ok), "pricePerHour must have at most 2 decimals" },
			{ field("name", "\"x\"", "MOBILE", "null", ok), "pricePerHour is required" },
			{ field("name", "\"x\"", "MOBILE", "100000000", ok), "pricePerHour must not be more than" },
			{ "{\"name\":\"x\",\"type\":\"FIXED\",\"pricePerHour\":1}", "windows is required" },
			{ "{\"name\":\"x\",\"type\":\"FIXED\",\"pricePerHour\":1,\"description\":\"" + "d".repeat(256)
					+ "\",\"windows\":[]}", "description must be at most 255" },
			{ "{\"name\":\"x\",\"type\":\"FIXED\",\"pricePerHour\":1,\"position\":\"" + "p".repeat(256)
					+ "\",\"windows\":[]}", "position must be at most 255" },
			{ window("MONDAY", "12:00", "08:00", "STUDENT"), "Window 1: start must be before end" },
			{ window("MONDAY", "08:00", "08:00", "STUDENT"), "Window 1: start must be before end" },
			{ window("MONDAY", "08:10", "12:00", "STUDENT"), "Window 1: start and end must lie on the 30-minute slot grid" },
			{ window("MONDAY", "08:00", "12:15", "STUDENT"), "Window 1: start and end must lie on the 30-minute slot grid" },
			{ window("MONDAY", "8:00", "12:00", "STUDENT"), "Window 1: start must be a time like 08:00" },
			{ window("MONDAY", "08:00", "25:00", "STUDENT"), "Window 1: end must be a time like 08:00" },
			{ window("MONDAY", "08:00", "24:00", "STUDENT"), "Window 1: end must be a time like 08:00" },
			{ window("MONDAY", "null", "12:00", "STUDENT"), "Window 1: start must be a time like 08:00" },
			{ window("FUNDAY", "08:00", "12:00", "STUDENT"), "Window 1: dayOfWeek must be MONDAY" },
			{ window("monday", "08:00", "12:00", "STUDENT"), "Window 1: dayOfWeek must be MONDAY" },
			{ window("MONDAY", "08:00", "12:00", "ADMIN"), "Window 1: permittedRole must be STUDENT or STAFF" },
			{ window("MONDAY", "08:00", "12:00", "null"), "Window 1: permittedRole must be STUDENT or STAFF" },
			{ request("x", ok + ",null"), "Window 2: is empty" },
			// the second window is the invalid one
			{ request("x", ok + "," + windowJson("TUESDAY", "09:00", "09:00", "STAFF")), "Window 2: start must be before end" },
			// overlap of the same role on the same day
			{ request("x", ok + "," + windowJson("MONDAY", "11:30", "13:00", "STUDENT")),
					"Windows 1 and 2 overlap on monday for STUDENT" },
			{ request("x", ok + "," + ok), "Windows 1 and 2 overlap on monday for STUDENT" },
			{ request("x", windowJson("MONDAY", "08:00", "18:00", "STAFF") + "," + windowJson("MONDAY", "10:00", "11:00", "STAFF")),
					"Windows 1 and 2 overlap on monday for STAFF" },
		};
		for (String[] c : cases) {
			send(post("/admin/resources"), c[0])
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
				.andExpect(jsonPath("$.detail", containsString(c[1])));
		}
		send(post("/admin/resources"), "{").andExpect(status().isBadRequest());
		assertThat(count("resource")).isZero();
		assertThat(count("availability")).isZero();
		assertThat(count("audit_log")).isZero();
	}

	// --- read ---

	@Test
	void getReturnsAllFieldsAndWindowsOfAllRoles() throws Exception {
		long id = data.resource("Lab", "3D printers", "FIXED", "12.50", "INACTIVE", "Building C");
		data.window(id, 1, "09:00", "17:00", "STAFF");
		data.window(id, 0, "08:00", "12:00", "STUDENT");
		data.window(id, 0, "08:00", "12:00", "STAFF");

		mvc.perform(get("/admin/resources/{id}", id).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.name").value("Lab"))
			.andExpect(jsonPath("$.description").value("3D printers"))
			.andExpect(jsonPath("$.type").value("FIXED"))
			.andExpect(jsonPath("$.position").value("Building C"))
			.andExpect(jsonPath("$.pricePerHour").value("12.50"))
			.andExpect(jsonPath("$.status").value("INACTIVE"))
			.andExpect(jsonPath("$.timeZone").value("Europe/Zurich"))
			.andExpect(jsonPath("$.windows[*].dayOfWeek", contains("MONDAY", "MONDAY", "TUESDAY")))
			.andExpect(jsonPath("$.windows[*].permittedRole", contains("STAFF", "STUDENT", "STAFF")));

		mvc.perform(get("/admin/resources/{id}", id + 1000).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void listIncludesInactiveAndFiltersByStatusAndName() throws Exception {
		long bike = data.resource("Cargo Bike 1", null, "MOBILE", "5.00", "ACTIVE", null);
		long room = data.resource("Project Room", null, "FIXED", "0.00", "ACTIVE", null);
		long beamer = data.resource("Old beamer", null, "MOBILE", "2.00", "INACTIVE", null);
		data.resource("100%_done", null, "MOBILE", "2.00", "ACTIVE", null);
		data.terminal(bike, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		data.terminal(beamer, BleTestKeys.randomPublicKeyB64u(), "REMOVED");
		long beamerTerminal = data.terminal(beamer, BleTestKeys.randomPublicKeyB64u(), "INACTIVE");

		list("").andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.items[*].name", contains("100%_done", "Cargo Bike 1", "Old beamer", "Project Room")))
			.andExpect(jsonPath("$.items[1].status").value("ACTIVE"))
			.andExpect(jsonPath("$.items[1].pricePerHour").value("5.00"))
			.andExpect(jsonPath("$.items[1].terminal.status").value("ACTIVE"))
			.andExpect(jsonPath("$.items[2].status").value("INACTIVE"))
			// the REMOVED terminal is not shown, the INACTIVE one is
			.andExpect(jsonPath("$.items[2].terminal.id").value(beamerTerminal))
			.andExpect(jsonPath("$.items[2].terminal.status").value("INACTIVE"))
			.andExpect(jsonPath("$.items[3].terminal").value(nullValue()));

		list("?status=INACTIVE").andExpect(jsonPath("$.total").value(1))
			.andExpect(jsonPath("$.items[0].id").value(beamer));
		list("?status=ACTIVE").andExpect(jsonPath("$.total").value(3));
		list("?q=ROOM").andExpect(jsonPath("$.items[*].id", contains((int) room)));
		list("?q=BEAMER&status=INACTIVE").andExpect(jsonPath("$.total").value(1));
		list("?q=BEAMER&status=ACTIVE").andExpect(jsonPath("$.total").value(0));
		// % and _ are searched literally
		list("?q=%25").andExpect(jsonPath("$.total").value(1));
		list("?q=_").andExpect(jsonPath("$.total").value(1));
		list("?q=%20%20").andExpect(jsonPath("$.total").value(4));

		list("?size=2&page=1").andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.page").value(1))
			.andExpect(jsonPath("$.size").value(2))
			.andExpect(jsonPath("$.items[*].name", contains("Old beamer", "Project Room")));
		list("?status=GONE").andExpect(status().isBadRequest());
		list("?size=0").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		list("?size=101").andExpect(status().isBadRequest());
		list("?page=-1").andExpect(status().isBadRequest());
	}

	// --- update ---

	@Test
	void updateReplacesFieldsAndAllWindows() throws Exception {
		long id = data.resource("Room", "Old", "FIXED", "1.00", "ACTIVE", "A");
		data.window(id, 0, "08:00", "12:00", "STUDENT");
		data.window(id, 1, "08:00", "12:00", "STUDENT");

		send(put("/admin/resources/{id}", id), """
				{"name":"Room 2","description":null,"type":"MOBILE","position":"B","pricePerHour":2.5,
				 "windows":[{"dayOfWeek":"FRIDAY","start":"09:00","end":"10:00","permittedRole":"STAFF"}]}""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.name").value("Room 2"))
			.andExpect(jsonPath("$.description").value(nullValue()))
			.andExpect(jsonPath("$.type").value("MOBILE"))
			.andExpect(jsonPath("$.pricePerHour").value("2.50"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.windows.length()").value(1))
			.andExpect(jsonPath("$.windows[0].dayOfWeek").value("FRIDAY"));

		assertThat(jdbc.queryForList("SELECT day_of_week FROM availability WHERE resource_id = ?", Integer.class, id))
			.containsExactly(4);
		assertThat(count("resource")).isEqualTo(1);
		Map<String, Object> audit = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'RESOURCE_UPDATED'");
		assertThat(audit.get("actor_user_id")).isEqualTo(admin);
		assertThat(audit.get("target_id")).isEqualTo(id);
		assertThat(audit.get("details").toString()).contains("\"previousPricePerHour\"", "1.00", "2.50");
	}

	@Test
	void updateDoesNotChangeTheStatus() throws Exception {
		long id = data.resource("Room", null, "FIXED", "1.00", "INACTIVE", null);
		send(put("/admin/resources/{id}", id), valid("Room")).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("INACTIVE"));
	}

	@Test
	void anInvalidUpdateChangesNothing() throws Exception {
		long id = data.resource("Room", null, "FIXED", "1.00", "ACTIVE", null);
		data.window(id, 0, "08:00", "12:00", "STUDENT");

		send(put("/admin/resources/{id}", id), request("Changed", """
				{"dayOfWeek":"MONDAY","start":"08:00","end":"12:00","permittedRole":"STUDENT"},
				{"dayOfWeek":"MONDAY","start":"09:00","end":"10:00","permittedRole":"STUDENT"}"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

		assertThat(jdbc.queryForObject("SELECT name FROM resource WHERE id = ?", String.class, id)).isEqualTo("Room");
		assertThat(jdbc.queryForList("SELECT start_time::text FROM availability WHERE resource_id = ?", String.class,
				id)).containsExactly("08:00:00");
		assertThat(count("audit_log")).isZero();
	}

	@Test
	void updateOfAnUnknownResourceIsNotFound() throws Exception {
		send(put("/admin/resources/{id}", 4711), valid("x")).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void aPriceChangeOnlyAppliesToNewBookings() throws Exception {
		long id = data.resource("Room", null, "FIXED", "10.00", "ACTIVE", null);
		for (int day = 0; day < 7; day++) {
			data.window(id, day, "00:00", "23:30", "STUDENT");
		}
		ZonedDateTime tomorrow = NOW.atZone(ZONE).plusDays(1).withHour(10).withMinute(0).withSecond(0).withNano(0);
		long first = bookingId(book(id, tomorrow));
		assertThat(price(first)).isEqualTo("10.00");

		send(put("/admin/resources/{id}", id), """
				{"name":"Room","type":"FIXED","pricePerHour":20,
				 "windows":[%s]}""".formatted(String.join(",", java.util.stream.IntStream.range(0, 7).mapToObj(d ->
						windowJson(java.time.DayOfWeek.of(d + 1).name(), "00:00", "23:30", "STUDENT")).toList())))
			.andExpect(status().isOk());

		long second = bookingId(book(id, tomorrow.plusHours(2)));
		assertThat(price(first)).isEqualTo("10.00");
		assertThat(price(second)).isEqualTo("20.00");
		mvc.perform(get("/bookings/{id}", first).header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(jsonPath("$.price").value("10.00"));
	}

	// --- status (FR-03.02) ---

	@Test
	void deactivatingKeepsBookingsWhoseCheckInWindowHasOpened() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		// the check-in window opens at start − 10 min (D12); adjacent bookings, so no overlap
		long inWindow = data.booking(student, room, NOW.plusSeconds(300), NOW.plusSeconds(600), "BOOKED");
		long atCutoff = data.booking(student, room, NOW.plusSeconds(600), NOW.plusSeconds(900), "BOOKED");
		long changeable = data.booking(student, room, NOW.plusSeconds(900), NOW.plusSeconds(2_700), "BOOKED");

		setStatus(room, "INACTIVE")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.cancelledBookings").value(1));

		assertThat(data.bookingStatus(inWindow)).isEqualTo("BOOKED");   // start = now + 5 min
		assertThat(data.bookingStatus(atCutoff)).isEqualTo("BOOKED");   // start = now + 10 min, window just opened
		assertThat(data.bookingStatus(changeable)).isEqualTo("CANCELLED"); // start = now + 15 min
		assertThat(events.stream(BookingCancelled.class)).containsExactly(new BookingCancelled(changeable));
	}

	@Test
	void deactivatingCancelsOnlyFutureBookedBookings() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		long other = data.resource("Other", null, "FIXED", "5.00", "ACTIVE", null);
		Instant now = NOW;
		long future1 = data.booking(student, room, now.plusSeconds(86_400), now.plusSeconds(90_000), "BOOKED");
		long future2 = data.booking(student, room, now.plusSeconds(172_800), now.plusSeconds(176_400), "BOOKED");
		long started = data.booking(student, room, now.minusSeconds(7_200), now.minusSeconds(3_600), "BOOKED");
		long checkedIn = data.booking(student, room, now.minusSeconds(1_800), now.plusSeconds(1_800), "CHECKED_IN");
		long completed = data.booking(student, room, now.plusSeconds(3_600), now.plusSeconds(7_200), "COMPLETED");
		long cancelled = data.booking(student, room, now.plusSeconds(3_600), now.plusSeconds(7_200), "CANCELLED");
		long noShow = data.booking(student, room, now.plusSeconds(10_000), now.plusSeconds(12_000), "NO_SHOW");
		long elsewhere = data.booking(student, other, now.plusSeconds(86_400), now.plusSeconds(90_000), "BOOKED");

		setStatus(room, "INACTIVE")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(room))
			.andExpect(jsonPath("$.status").value("INACTIVE"))
			.andExpect(jsonPath("$.cancelledBookings").value(2));

		assertThat(data.bookingStatus(future1)).isEqualTo("CANCELLED");
		assertThat(data.bookingStatus(future2)).isEqualTo("CANCELLED");
		assertThat(data.bookingStatus(started)).isEqualTo("BOOKED");
		assertThat(data.bookingStatus(checkedIn)).isEqualTo("CHECKED_IN");
		assertThat(data.bookingStatus(completed)).isEqualTo("COMPLETED");
		assertThat(data.bookingStatus(cancelled)).isEqualTo("CANCELLED");
		assertThat(data.bookingStatus(noShow)).isEqualTo("NO_SHOW");
		assertThat(data.bookingStatus(elsewhere)).isEqualTo("BOOKED");
		assertThat(jdbc.queryForObject("SELECT status FROM resource WHERE id = ?", String.class, room))
			.isEqualTo("INACTIVE");

		// one BookingCancelled per booking, so each owner gets the normal cancellation mail
		assertThat(events.stream(BookingCancelled.class))
			.containsExactlyInAnyOrder(new BookingCancelled(future1), new BookingCancelled(future2));

		Map<String, Object> audit = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'RESOURCE_STATUS_CHANGED'");
		assertThat(audit.get("actor_user_id")).isEqualTo(admin);
		assertThat(audit.get("target_id")).isEqualTo(room);
		assertThat(audit.get("details").toString()).contains("\"cancelledBookings\"", "2", "ACTIVE", "INACTIVE");
	}

	@Test
	void anInactiveResourceIsHiddenAndCannotBeBookedOrUsedForWalkIn() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		for (int day = 0; day < 7; day++) {
			data.window(room, day, "08:00", "18:00", "STUDENT");
		}
		// the booking API uses the real time, the walk-in uses the application clock: Monday 10:00 is inside the window
		mvc.perform(get("/resources").header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(jsonPath("$[0].id").value(room));
		mvc.perform(post("/resources/{id}/walk-in", room).header(HttpHeaders.AUTHORIZATION, studentAuth)
			.contentType(MediaType.APPLICATION_JSON).content("{\"durationMinutes\":30}"))
			.andExpect(status().isCreated());
		data.deleteBookings();

		setStatus(room, "INACTIVE").andExpect(status().isOk());

		mvc.perform(get("/resources").header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
		mvc.perform(get("/resources/{id}", room).header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(status().isNotFound());
		ZonedDateTime tomorrow = NOW.atZone(ZONE).plusDays(1).withHour(10).withMinute(0).withSecond(0).withNano(0);
		book(room, tomorrow).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		mvc.perform(post("/resources/{id}/walk-in", room).header(HttpHeaders.AUTHORIZATION, studentAuth)
			.contentType(MediaType.APPLICATION_JSON).content("{\"durationMinutes\":30}"))
			.andExpect(status().isNotFound());
		mvc.perform(get("/resources/{id}/walk-in", room).header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(status().isNotFound());
		// not even an admin can start a walk-in
		mvc.perform(post("/resources/{id}/walk-in", room).header(HttpHeaders.AUTHORIZATION, adminAuth)
			.contentType(MediaType.APPLICATION_JSON).content("{\"durationMinutes\":30}"))
			.andExpect(status().isNotFound());
		assertThat(data.bookingCount()).isZero();

		// admins still see it
		list("?status=INACTIVE").andExpect(jsonPath("$.items[0].id").value(room));
	}

	@Test
	void reactivatingMakesTheResourceBookableAgainWithoutCancelling() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "INACTIVE", null);
		for (int day = 0; day < 7; day++) {
			data.window(room, day, "08:00", "18:00", "STUDENT");
		}
		long booking = data.booking(student, room, NOW.plusSeconds(86_400), NOW.plusSeconds(90_000), "BOOKED");

		setStatus(room, "ACTIVE").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.cancelledBookings").value(0));

		assertThat(data.bookingStatus(booking)).isEqualTo("BOOKED");
		assertThat(events.stream(BookingCancelled.class)).isEmpty();
		mvc.perform(get("/resources/{id}", room).header(HttpHeaders.AUTHORIZATION, studentAuth))
			.andExpect(status().isOk());
		assertThat(jdbc.queryForObject("SELECT details->>'to' FROM audit_log WHERE action = 'RESOURCE_STATUS_CHANGED'",
				String.class)).isEqualTo("ACTIVE");
	}

	@Test
	void theSameStatusAgainIsNoChange() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		setStatus(room, "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.cancelledBookings").value(0));
		assertThat(count("audit_log")).isZero();

		setStatus(room, "INACTIVE").andExpect(status().isOk());
		setStatus(room, "INACTIVE").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("INACTIVE"))
			.andExpect(jsonPath("$.cancelledBookings").value(0));
		assertThat(count("audit_log")).isEqualTo(1);
	}

	@Test
	void invalidStatusRequestsAreRejected() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		for (String body : new String[] { "{}", "{\"status\":null}", "{\"status\":\"REMOVED\"}",
				"{\"status\":\"active\"}" }) {
			send(patch("/admin/resources/{id}/status", room), body).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
				.andExpect(jsonPath("$.detail").value("status must be ACTIVE or INACTIVE."));
		}
		send(patch("/admin/resources/{id}/status", 4711), "{\"status\":\"INACTIVE\"}")
			.andExpect(status().isNotFound());
		assertThat(jdbc.queryForObject("SELECT status FROM resource", String.class)).isEqualTo("ACTIVE");
	}

	@Test
	void resourcesCannotBeDeleted() throws Exception {
		long room = data.resource("Room", null, "FIXED", "5.00", "ACTIVE", null);
		mvc.perform(delete("/admin/resources/{id}", room).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isMethodNotAllowed());
		assertThat(count("resource")).isEqualTo(1);
	}

	// --- helpers ---

	private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
			String body) throws Exception {
		return mvc.perform(builder.header(HttpHeaders.AUTHORIZATION, adminAuth)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private ResultActions setStatus(long id, String status) throws Exception {
		return send(patch("/admin/resources/{id}/status", id), "{\"status\":\"" + status + "\"}");
	}

	/** {@code query} is already URL-encoded; a URI is not encoded a second time (a URL template would turn %25 into %2525). */
	private ResultActions list(String query) throws Exception {
		return mvc.perform(get(java.net.URI.create("/admin/resources" + query)).header(HttpHeaders.AUTHORIZATION, adminAuth));
	}

	/** A student books one hour starting at the given local time. */
	private ResultActions book(long resourceId, ZonedDateTime start) throws Exception {
		return mvc.perform(post("/bookings").header(HttpHeaders.AUTHORIZATION, studentAuth)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"resourceId\":" + resourceId + ",\"start\":\"" + start.toOffsetDateTime() + "\",\"end\":\""
					+ start.plusHours(1).toOffsetDateTime() + "\"}"));
	}

	private long bookingId(ResultActions booking) throws Exception {
		return id(booking.andExpect(status().isCreated()));
	}

	private String price(long bookingId) {
		return jdbc.queryForObject("SELECT locked_price::text FROM booking WHERE id = ?", String.class, bookingId);
	}

	private int count(String table) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
	}

	private static long id(ResultActions actions) throws Exception {
		return ((Number) JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
	}

	private static String valid(String name) {
		return request(name, windowJson("MONDAY", "08:00", "12:00", "STUDENT"));
	}

	private static String request(String name, String windows) {
		return "{\"name\":\"" + name + "\",\"type\":\"FIXED\",\"pricePerHour\":1,\"windows\":[" + windows + "]}";
	}

	private static String field(String ignored, String name, String type, String price, String window) {
		return "{\"name\":" + name + ",\"type\":" + quoteUnlessNull(type) + ",\"pricePerHour\":" + price
				+ ",\"windows\":[" + window + "]}";
	}

	private static String window(String day, String start, String end, String role) {
		return request("x", windowJson(day, start, end, role));
	}

	private static String windowJson(String day, String start, String end, String role) {
		return "{\"dayOfWeek\":" + quoteUnlessNull(day) + ",\"start\":" + quoteUnlessNull(start) + ",\"end\":"
				+ quoteUnlessNull(end) + ",\"permittedRole\":" + quoteUnlessNull(role) + "}";
	}

	private static String quoteUnlessNull(String value) {
		return "null".equals(value) ? "null" : "\"" + value + "\"";
	}

}
