package ch.hslu.blebooking.backend.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import ch.hslu.blebooking.backend.common.TestData;

/**
 * V7 on a database that already has terminals (docs/api/ble-protocol.md §13.6): migrates a separate database to V6,
 * inserts a terminal like before, then migrates to V7.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class TerminalStatusMigrationIT {

	private static final String DATABASE = "v7_migration_check";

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
	void existingTerminalsBecomeRemovedAndAReplacementIsPossible() {
		migrate("6");
		long resource = new TestData(jdbc).resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long old = jdbc.queryForObject(
				"INSERT INTO terminal (public_key, status, resource_id) VALUES ('not-a-key', 'ONLINE', ?) RETURNING id",
				Long.class, resource);

		migrate("7");

		Map<String, Object> row = jdbc.queryForMap("SELECT status, created_at FROM terminal WHERE id = ?", old);
		assertThat(row.get("status")).isEqualTo("REMOVED");
		assertThat(row.get("created_at")).isNotNull();

		// UNIQUE(resource_id) is gone: a replacement can be registered next to the REMOVED one
		jdbc.update("INSERT INTO terminal (public_key, status, resource_id) VALUES ('k1', 'ACTIVE', ?)", resource);
		// ... but only one not-REMOVED terminal per resource (D-S8)
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO terminal (public_key, status, resource_id) VALUES ('k2', 'INACTIVE', ?)", resource))
			.isInstanceOf(DataIntegrityViolationException.class);
		// and only the three status values
		long other = new TestData(jdbc).resource("Room", null, "FIXED", "0.00", "ACTIVE", "D");
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO terminal (public_key, status, resource_id) VALUES ('k3', 'ONLINE', ?)", other))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void emptyTerminalTableMigrates() {
		migrate("7");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM terminal", Integer.class)).isZero();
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
