package ch.hslu.blebooking.backend.resource.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;

/**
 * Dev profile without {@code app.ble.seed-test-terminal} (the default, as on Railway): the dev resources are
 * created, but no terminal with the public test-vector key.
 */
@SpringBootTest
@ActiveProfiles({ "test", "dev" })
@Import(TestcontainersConfiguration.class)
class DevSeedWithoutTestTerminalIT {

	@Autowired
	private DevResourceInitializer initializer;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void noTestTerminalWithoutTheFlag() {
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM resource WHERE name = 'Nintendo Game Boy'",
				Integer.class)).isEqualTo(1);
		assertThat(terminalCount()).isZero();

		initializer.run(new DefaultApplicationArguments());

		assertThat(terminalCount()).isZero();
	}

	private int terminalCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM terminal", Integer.class);
	}

}
