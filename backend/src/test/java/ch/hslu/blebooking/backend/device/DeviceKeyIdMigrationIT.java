package ch.hslu.blebooking.backend.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;

/**
 * V6 on a database that already has devices (docs/architecture/data-model.md): migrates a separate database to V5,
 * inserts devices like before, then migrates to V6.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class DeviceKeyIdMigrationIT {

	private static final String DATABASE = "v6_migration_check";

	@Autowired
	private PostgreSQLContainer postgres;

	@Autowired
	private JdbcTemplate mainJdbc;

	private DriverManagerDataSource dataSource;
	private JdbcTemplate jdbc;

	@BeforeEach
	void createDatabase() {
		mainJdbc.execute("DROP DATABASE IF EXISTS " + DATABASE);
		mainJdbc.execute("CREATE DATABASE " + DATABASE);
		String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + DATABASE + "$1");
		dataSource = new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword());
		jdbc = new JdbcTemplate(dataSource);
	}

	@AfterEach
	void dropDatabase() {
		mainJdbc.execute("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
	}

	@Test
	void existingDevicesGetLegacyKeyIdAndAreRevoked() {
		migrate("5");
		long user = jdbc.queryForObject("""
				INSERT INTO "user" (email, username, password_hash, role, status, first_name, last_name, failed_attempts)
				VALUES ('u@test.com', 'u', NULL, 'STUDENT', 'ACTIVE', 'Test', 'User', 0) RETURNING id
				""", Long.class);
		long active = jdbc.queryForObject(
				"INSERT INTO device (user_id, name, public_key) VALUES (?, 'Old phone', 'not-a-key') RETURNING id",
				Long.class, user);
		long revoked = jdbc.queryForObject("""
				INSERT INTO device (user_id, name, public_key, revoked_at)
				VALUES (?, 'Older phone', 'not-a-key', TIMESTAMPTZ '2026-01-01 00:00:00Z') RETURNING id
				""", Long.class, user);

		migrate("6");

		List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, key_id, revoked_at FROM device ORDER BY id");
		assertThat(rows).hasSize(2);
		assertThat(rows.get(0).get("key_id")).isEqualTo("legacy-" + active);
		assertThat(rows.get(0).get("revoked_at")).isNotNull();
		assertThat(rows.get(1).get("key_id")).isEqualTo("legacy-" + revoked);
		assertThat(rows.get(1).get("revoked_at").toString()).startsWith("2026-01-01");

		// key_id is NOT NULL and UNIQUE from now on
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO device (user_id, name, public_key) VALUES (?, 'x', 'y')", user))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO device (user_id, name, public_key, key_id) VALUES (?, 'x', 'y', ?)", user,
				"legacy-" + active))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void emptyDeviceTableMigrates() {
		migrate("6");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM device", Integer.class)).isZero();
	}

	private void migrate(String target) {
		Flyway.configure()
			.dataSource(dataSource)
			.locations("classpath:db/migration")
			.target(target)
			.load()
			.migrate();
	}

}
