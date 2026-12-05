package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;

/**
 * V8 on a database that already has bookings and receipts (docs/api/ble-protocol.md §13.6): migrates a separate
 * database to V7, inserts rows like before, then migrates to V8.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ReceiptLifecycleMigrationIT {

	private static final String DATABASE = "v8_migration_check";
	private static final Instant START = Instant.parse("2026-11-02T08:00:00Z");
	private static final Instant END = Instant.parse("2026-11-02T09:00:00Z");
	/** Longer than the new VARCHAR(86), as V1 allowed 255. */
	private static final String LEGACY_SIGNATURE = "s".repeat(120);

	@Autowired
	private PostgreSQLContainer postgres;

	@Autowired
	private JdbcTemplate mainJdbc;

	private DriverManagerDataSource dataSource;
	private JdbcTemplate jdbc;
	private TestData data;

	@BeforeEach
	void createDatabase() {
		mainJdbc.execute("DROP DATABASE IF EXISTS " + DATABASE);
		mainJdbc.execute("CREATE DATABASE " + DATABASE);
		String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
		dataSource = new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);
		data = new TestData(jdbc);
	}

	@AfterEach
	void dropDatabase() {
		mainJdbc.execute("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
	}

	@Test
	void existingBookingsKeepTheirDataAndGetEmptyLifecycleColumns() {
		migrate("7");
		long user = data.user("anna", "STUDENT");
		long resource = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long booked = data.booking(user, resource, START, END, "BOOKED");
		long completed = data.booking(user, resource, START.plusSeconds(7200), END.plusSeconds(7200), "COMPLETED");
		long cancelled = data.booking(user, resource, START, END, "CANCELLED");

		migrate("8");

		for (long id : List.of(booked, completed, cancelled)) {
			Map<String, Object> row = jdbc.queryForMap(
					"SELECT user_id, actual_start, actual_end, end_reason FROM booking WHERE id = ?", id);
			assertThat(row.get("user_id")).isEqualTo(user);
			assertThat(row.get("actual_start")).isNull();
			assertThat(row.get("actual_end")).isNull();
			assertThat(row.get("end_reason")).isNull();
		}
		assertThat(data.bookingStatus(booked)).isEqualTo("BOOKED");
		assertThat(data.bookingStatus(completed)).isEqualTo("COMPLETED");
		assertThat(data.bookingStatus(cancelled)).isEqualTo("CANCELLED");
	}

	@Test
	void bookingStatusAndEndColumnsAreChecked() {
		migrate("8");
		long user = data.user("anna", "STUDENT");
		long resource = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long booking = data.booking(user, resource, START, END, "BOOKED");

		// NO_SHOW is a valid status (§13.6) ...
		jdbc.update("UPDATE booking SET status = 'NO_SHOW' WHERE id = ?", booking);
		// ... an unknown one is not
		assertThatThrownBy(() -> jdbc.update("UPDATE booking SET status = 'ONLINE' WHERE id = ?", booking))
			.isInstanceOf(DataIntegrityViolationException.class);
		// actual_end and end_reason only together
		assertThatThrownBy(() -> jdbc.update("UPDATE booking SET end_reason = 'CHECK_OUT' WHERE id = ?", booking))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE booking SET actual_end = NOW() WHERE id = ?", booking))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"UPDATE booking SET actual_end = NOW(), end_reason = 'LOST' WHERE id = ?", booking))
			.isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("""
				UPDATE booking SET status = 'COMPLETED', actual_start = ?, actual_end = ?, end_reason = 'MISSING_CHECKOUT'
				WHERE id = ?""", utc(START), utc(END), booking);
		assertThat(data.bookingStatus(booking)).isEqualTo("COMPLETED");
	}

	@Test
	void existingReceiptsAreArchivedUnchanged() {
		migrate("7");
		long user = data.user("anna", "STUDENT");
		long resource = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long terminal = data.terminal(resource, "not-a-key", "REMOVED");
		long booking = data.booking(user, resource, START, END, "CHECKED_IN");
		UUID legacy = jdbc.queryForObject("""
				INSERT INTO receipt (booking_id, terminal_id, ticket_id, type, receipt_time, signature)
				VALUES (?, ?, 17, 'ENTRY', ?, ?) RETURNING id
				""", UUID.class, booking, terminal, utc(START), LEGACY_SIGNATURE);

		migrate("8");

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM receipt", Integer.class)).isZero();
		Map<String, Object> archived = jdbc.queryForMap("SELECT * FROM receipt_v1_archive WHERE id = ?", legacy);
		assertThat(archived.get("booking_id")).isEqualTo(booking);
		assertThat(archived.get("terminal_id")).isEqualTo(terminal);
		assertThat(archived.get("ticket_id")).isEqualTo(17L);
		assertThat(archived.get("type")).isEqualTo("ENTRY");
		assertThat(archived.get("signature")).isEqualTo(LEGACY_SIGNATURE);
		assertThat(archived.get("received_at")).isNotNull();
		assertThat(archived.get("archived_at")).isNotNull();

		// the archive stays linked: deleting the booking removes its archived receipts
		jdbc.update("DELETE FROM booking WHERE id = ?", booking);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM receipt_v1_archive", Integer.class)).isZero();
	}

	@Test
	void oneReceiptPerTerminalAndEventNumber() {
		migrate("8");
		long user = data.user("anna", "STUDENT");
		long locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long room = data.resource("Room", null, "FIXED", "0.00", "ACTIVE", "B");
		long terminal = data.terminal(locker, "k1", "ACTIVE");
		long otherTerminal = data.terminal(room, "k2", "ACTIVE");
		long booking = data.booking(user, locker, START, END, "BOOKED");

		insertCheckIn(booking, terminal, 1);
		insertCheckIn(booking, otherTerminal, 1); // same en, other terminal

		assertThatThrownBy(() -> insertCheckIn(booking, terminal, 1)).isInstanceOf(DuplicateKeyException.class);
	}

	@Test
	void receiptFieldsAreChecked() {
		migrate("8");
		long user = data.user("anna", "STUDENT");
		long resource = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long terminal = data.terminal(resource, "k1", "ACTIVE");
		long booking = data.booking(user, resource, START, END, "BOOKED");

		// event numbers start at 1
		assertThatThrownBy(() -> insert(booking, terminal, 0, "CHECK_IN", UUID.randomUUID(), UUID.randomUUID(), "T"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// only the three event types
		assertThatThrownBy(() -> insert(booking, terminal, 1, "ENTRY", UUID.randomUUID(), null, "T"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// only T and U
		assertThatThrownBy(() -> insert(booking, terminal, 1, "CHECK_OUT", UUID.randomUUID(), null, "X"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// jti only on CHECK_IN
		assertThatThrownBy(() -> insert(booking, terminal, 1, "CHECK_IN", UUID.randomUUID(), null, "T"))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> insert(booking, terminal, 1, "CHECK_OUT", UUID.randomUUID(), UUID.randomUUID(), "T"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// op only missing on AUTO_END
		assertThatThrownBy(() -> insert(booking, terminal, 1, "CHECK_OUT", null, null, "T"))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> insert(booking, terminal, 1, "AUTO_END", UUID.randomUUID(), null, "T"))
			.isInstanceOf(DataIntegrityViolationException.class);

		insert(booking, terminal, 1, "CHECK_IN", UUID.randomUUID(), UUID.randomUUID(), "T");
		insert(booking, terminal, 2, "CHECK_OUT", UUID.randomUUID(), null, "U");
		insert(booking, terminal, 3, "AUTO_END", null, null, "T");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM receipt", Integer.class)).isEqualTo(3);
	}

	@Test
	void emptyDatabaseMigrates() {
		migrate("8");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM receipt", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM receipt_v1_archive", Integer.class)).isZero();
	}

	private void insertCheckIn(long booking, long terminal, long eventNumber) {
		insert(booking, terminal, eventNumber, "CHECK_IN", UUID.randomUUID(), UUID.randomUUID(), "T");
	}

	private void insert(long booking, long terminal, long eventNumber, String type, UUID operationId, UUID ticketJti,
			String timeQuality) {
		jdbc.update("""
				INSERT INTO receipt (booking_id, terminal_id, event_number, type, operation_id, ticket_jti,
				                     device_key_id, receipt_time, time_quality, signature, raw)
				VALUES (?, ?, ?, ?, ?, ?, 'dkid-0123456789abcdefg', ?, ?, 'sig', '{}'::jsonb)
				""", booking, terminal, eventNumber, type, operationId, ticketJti, utc(START), timeQuality);
	}

	private void migrate(String target) {
		Flyway.configure()
			.dataSource(dataSource)
			.locations("classpath:db/migration")
			.target(target)
			.load()
			.migrate();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
