package ch.hslu.blebooking.backend.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class InvoiceBillingIT {
	@Autowired private JdbcTemplate jdbc;
	@Autowired private ApplicationEventPublisher events;
	@Autowired private WebApplicationContext context;
	@Autowired private PlatformTransactionManager transactions;
	@Autowired private Clock clock;
	@Value("${app.jwt.secret}") private String secret;
	private MockMvc mvc;
	private long user;
	private long other;
	private long admin;
	private long booking;
	private long cancelledBooking;
	private Instant start;
	private Instant end;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		user = data.user("invoice-user", "STUDENT");
		other = data.user("invoice-other", "STUDENT");
		admin = data.user("invoice-admin", "ADMIN");
		long resource = data.resource("Invoice Room", null, "FIXED", "60.00", "ACTIVE", "Building A");
		start = Instant.parse("2026-10-01T08:00:00Z");
		end = start.plus(Duration.ofHours(1));
		booking = insertBooking(user, resource, "COMPLETED", "60.00");
		cancelledBooking = insertBooking(other, resource, "CANCELLED", "60.00");
	}

	@Test
	void listenerCreatesExactlyOnePdfInvoiceAndSkipsCancelledBooking() throws Exception {
		jdbc.update("UPDATE \"user\" SET first_name = ?, last_name = ?, email = ? WHERE id = ?",
				"Max", "Mustermann", "max.mustermann@example.com", user);
		BookingFinished completed = new BookingFinished(booking, BookingStatus.COMPLETED, start,
				end.plus(Duration.ofMinutes(15)),
				BookingEndReason.CHECK_OUT);
		publish(completed);
		publish(completed);
		publish(new BookingFinished(cancelledBooking, BookingStatus.COMPLETED, start, end,
				BookingEndReason.CHECK_OUT));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() ->
				assertThat(count(booking)).isEqualTo(1));
		assertThat(count(cancelledBooking)).isZero();
		byte[] pdf = jdbc.queryForObject("SELECT pdf_data FROM invoice WHERE booking_id = ?", byte[].class, booking);
		long invoiceId = jdbc.queryForObject("SELECT id FROM invoice WHERE booking_id = ?", Long.class, booking);
		LocalDate invoiceDate = LocalDate.now(clock.withZone(ZoneId.of("Europe/Zurich")));
		assertThat(jdbc.queryForObject("SELECT invoice_number FROM invoice WHERE id = ?", String.class, invoiceId))
				.startsWith("RE-" + invoiceDate.getYear() + "-");
		assertThat(jdbc.queryForObject("SELECT due_date FROM invoice WHERE id = ?", LocalDate.class, invoiceId))
				.isEqualTo(invoiceDate.plusDays(30));
		mvc.perform(get("/invoices/{id}/pdf", invoiceId).header("Authorization", bearer(user))
				.accept(MediaType.APPLICATION_PDF))
				.andExpect(status().isOk())
				.andExpect(content().contentType(MediaType.APPLICATION_PDF))
				.andExpect(content().bytes(pdf));
		String calculationJson = jdbc.queryForObject("SELECT calculation_json::text FROM invoice WHERE booking_id = ?",
				String.class, booking);
		assertThat(calculationJson.replace(": ", ":").replace(", ", ","))
				.contains("\"kind\":\"USAGE\"", "\"label\":\"Usage\"",
				"\"quantityMinutes\":60", "\"rate\":60.00000000", "\"kind\":\"OVERTIME\"",
				"\"label\":\"Overtime (factor 1.5)\"", "\"quantityMinutes\":15", "\"rate\":90.000000000");
		Path samplePdf = Path.of("target", "invoice-sample.pdf");
		Files.createDirectories(samplePdf.getParent());
		Files.write(samplePdf, pdf);
		try (var document = Loader.loadPDF(pdf)) {
			assertThat(document.getNumberOfPages()).isEqualTo(1);
			assertThat(new PDFTextStripper().getText(document))
				.contains("Invoice", "Due date", "Max Mustermann", "Risch-Rotkreuz", "Total CHF", "CH93",
							"Usage", "60 min", "Overtime (factor 1.5)", "15 min", "60.00", "82.50");
		}
	}

	@Test
	void zeroAmountIsAuditedAndCompletesTheEventWithoutCreatingInvoice() {
		long zeroResource = new TestData(jdbc).resource("Free Room", null, "FIXED", "0.00", "ACTIVE", "Building B");
		long zeroPriceBooking = insertBooking(user, zeroResource, "COMPLETED", "0.00");
		publish(new BookingFinished(zeroPriceBooking, BookingStatus.COMPLETED, start, end,
				BookingEndReason.CHECK_OUT));

		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
			assertThat(count(zeroPriceBooking)).isZero();
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'INVOICE_SKIPPED' "
					+ "AND target_entity = 'BOOKING' AND target_id = ? AND details ->> 'bookingId' = ? "
					+ "AND details ->> 'reason' = 'zero amount'", Integer.class,
					zeroPriceBooking, Long.toString(zeroPriceBooking))).isEqualTo(1);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_publication WHERE completion_date IS NULL",
					Integer.class)).isZero();
		});
	}

	@Test
	void pdfEmbedsFontForNamesWithExtendedCharacters() throws Exception {
		jdbc.update("UPDATE \"user\" SET first_name = ?, last_name = ? WHERE id = ?", "Çağla", "Łukasz", user);
		publish(new BookingFinished(booking, BookingStatus.COMPLETED, start, end, BookingEndReason.CHECK_OUT));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count(booking)).isEqualTo(1));
		byte[] pdf = jdbc.queryForObject("SELECT pdf_data FROM invoice WHERE booking_id = ?", byte[].class, booking);
		try (var document = Loader.loadPDF(pdf)) {
			assertThat(new PDFTextStripper().getText(document)).contains("Çağla", "Łukasz");
		}
	}

	@Test
	void foreignInvoiceIsHiddenAndUserCannotReadAdminList() throws Exception {
		publish(new BookingFinished(booking, BookingStatus.COMPLETED, start, end, BookingEndReason.CHECK_OUT));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count(booking)).isEqualTo(1));
		long id = jdbc.queryForObject("SELECT id FROM invoice WHERE booking_id = ?", Long.class, booking);
		mvc.perform(get("/invoices/{id}", id).header("Authorization", bearer(other)))
				.andExpect(status().isNotFound());
		// invoices stored before the English labels keep "Nutzung" in their calculation; the API still answers English
		jdbc.update("UPDATE invoice SET calculation_json = replace(calculation_json::text, '\"Usage\"', '\"Nutzung\"')::jsonb WHERE id = ?", id);
		mvc.perform(get("/invoices/{id}", id).header("Authorization", bearer(user)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.finalPrice").value("60.00"))
				.andExpect(jsonPath("$.resourceName").value("Invoice Room"))
				.andExpect(jsonPath("$.positions[0].kind").value("USAGE"))
				.andExpect(jsonPath("$.positions[0].label").value("Usage"))
				.andExpect(jsonPath("$.positions[0].quantityMinutes").value(60))
				.andExpect(jsonPath("$.positions[0].rate").value("60.00"))
				.andExpect(jsonPath("$.positions[0].amount").value("60.00"))
				.andExpect(jsonPath("$.bookedStart").value("2026-10-01T08:00:00Z"))
				.andExpect(jsonPath("$.bookedEnd").value("2026-10-01T09:00:00Z"));
		mvc.perform(get("/invoices/{id}/pdf", id).header("Authorization", bearer(other)))
				.andExpect(status().isNotFound());
		mvc.perform(get("/admin/invoices").header("Authorization", bearer(user)))
				.andExpect(status().isForbidden());
	}

	@Test
	void adminStatusChangeStoresActorAndPaidTimestamp() throws Exception {
		publish(new BookingFinished(booking, BookingStatus.COMPLETED, start, end, BookingEndReason.CHECK_OUT));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count(booking)).isEqualTo(1));
		long id = jdbc.queryForObject("SELECT id FROM invoice WHERE booking_id = ?", Long.class, booking);
		mvc.perform(get("/admin/invoices").header("Authorization", bearer(admin, "ADMIN")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].userName").exists())
				.andExpect(jsonPath("$.items[0].userEmail").value("invoice-user@test.com"))
				.andExpect(jsonPath("$.items[0].resourceName").value("Invoice Room"));
		mvc.perform(get("/admin/invoices?status=INVALID").header("Authorization", bearer(admin, "ADMIN")))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		mvc.perform(patch("/admin/invoices/{id}", id).header("Authorization", bearer(admin, "ADMIN"))
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"PAID\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
		assertThat(jdbc.queryForObject("SELECT status_changed_by FROM invoice WHERE id = ?", Long.class, id))
				.isEqualTo(admin);
		assertThat(jdbc.queryForObject("SELECT paid_at IS NOT NULL FROM invoice WHERE id = ?", Boolean.class, id))
				.isTrue();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'INVOICE_STATUS_CHANGED'",
				Integer.class)).isEqualTo(1);
	}

	@Test
	void noShowInvoiceIsCorrectedWhenTheCheckInArrivesLate() {
		// LATE_SYNC: the no-show job ran first, then the CHECK_IN and CHECK_OUT receipts arrive
		publish(new BookingFinished(booking, BookingStatus.NO_SHOW, null, null, null));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(finalPrice(booking)).isEqualTo("30.00"));
		long id = jdbc.queryForObject("SELECT id FROM invoice WHERE booking_id = ?", Long.class, booking);
		String number = jdbc.queryForObject("SELECT invoice_number FROM invoice WHERE id = ?", String.class, id);

		publish(new BookingFinished(booking, BookingStatus.COMPLETED, start, end, BookingEndReason.CHECK_OUT));

		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(finalPrice(booking)).isEqualTo("60.00"));
		assertThat(count(booking)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT invoice_number FROM invoice WHERE id = ?", String.class, id))
				.isEqualTo(number);
		assertThat(jdbc.queryForObject("SELECT calculation_json ->> 'noShow' FROM invoice WHERE id = ?", String.class,
				id)).isEqualTo("false");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'INVOICE_CORRECTED' "
				+ "AND target_id = ? AND details ->> 'oldTotal' = '30.00' AND details ->> 'newTotal' = '60.00'",
				Integer.class, id)).isEqualTo(1);
	}

	@Test
	void paidInvoiceIsNotChangedButFlaggedForAnAdmin() {
		publish(new BookingFinished(booking, BookingStatus.NO_SHOW, null, null, null));
		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(count(booking)).isEqualTo(1));
		long id = jdbc.queryForObject("SELECT id FROM invoice WHERE booking_id = ?", Long.class, booking);
		jdbc.update("UPDATE invoice SET status = 'PAID' WHERE id = ?", id);

		publish(new BookingFinished(booking, BookingStatus.COMPLETED, start, end, BookingEndReason.CHECK_OUT));

		await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> assertThat(jdbc.queryForObject(
				"SELECT COUNT(*) FROM audit_log WHERE action = 'INVOICE_CORRECTION_REQUIRED' AND target_id = ? "
						+ "AND outcome = 'WARNING'", Integer.class, id)).isEqualTo(1));
		assertThat(finalPrice(booking)).isEqualTo("30.00");
	}

	private String finalPrice(long bookingId) {
		// null while the invoice does not exist yet, so await() keeps polling instead of failing on the first try
		return jdbc.query("SELECT final_price::text FROM invoice WHERE booking_id = ?",
				(rs, row) -> rs.getString(1), bookingId).stream().findFirst().orElse(null);
	}

	private long insertBooking(long owner, long resourceId, String status, String price) {
		return jdbc.queryForObject("""
				INSERT INTO booking (user_id, resource_id, start_time, end_time, status, locked_price)
				VALUES (?, ?, ?, ?, ?, ?) RETURNING id
				""", Long.class, owner, resourceId, start.atOffset(ZoneOffset.UTC), end.atOffset(ZoneOffset.UTC), status,
				new BigDecimal(price));
	}

	private int count(long bookingId) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM invoice WHERE booking_id = ?", Integer.class, bookingId);
	}

	private void publish(BookingFinished event) {
		new TransactionTemplate(transactions).executeWithoutResult(status -> events.publishEvent(event));
	}

	private String bearer(long id) {
		return bearer(id, "STUDENT");
	}

	private String bearer(long id, String role) {
		return "Bearer " + TestJwt.token(secret, role, Long.toString(id));
	}
}
