package ch.hslu.blebooking.backend.resource.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.crypto.P256;
import ch.hslu.blebooking.backend.resource.ActiveTerminal;
import ch.hslu.blebooking.backend.resource.TerminalDirectory;

/**
 * Dev seed with {@code app.ble.seed-test-terminal=true}: the "Nintendo Game Boy" gets an ACTIVE terminal with the
 * test-vector terminal key, once. Runs with the dev profile (seed on) plus the test profile (test key, no ../.env
 * values). Without the flag see {@link DevSeedWithoutTestTerminalIT}.
 */
@SpringBootTest(properties = "app.ble.seed-test-terminal=true")
@ActiveProfiles({ "test", "dev" })
@Import(TestcontainersConfiguration.class)
class DevTerminalSeedIT {

	@Autowired
	private DevResourceInitializer initializer;

	@Autowired
	private TerminalDirectory directory;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void gameBoyHasTheTestVectorTerminalAndSeedIsIdempotent() {
		// the key is a valid P-256 point
		P256.parsePublicKey(DevResourceInitializer.TEST_VECTOR_TERMINAL_PUBLIC_KEY);
		assertThat(DevResourceInitializer.TEST_VECTOR_TERMINAL_PUBLIC_KEY)
			.isEqualTo("BOd05HH_mqDOFj1SCeVrnpPJjxAoQEORRlixpcYDoZKKViNzGCoIgQwOcQLEUDAEJb_SkS94LGioqFH_OwVVlQs");

		long gameBoy = jdbc.queryForObject("SELECT id FROM resource WHERE name = 'Nintendo Game Boy'", Long.class);
		ActiveTerminal terminal = directory.findActiveByResource(gameBoy).orElseThrow();
		assertThat(terminal.publicKey()).isEqualTo(DevResourceInitializer.TEST_VECTOR_TERMINAL_PUBLIC_KEY);

		initializer.run(new DefaultApplicationArguments());

		List<Map<String, Object>> terminals = jdbc.queryForList("SELECT id, status FROM terminal");
		assertThat(terminals).hasSize(1);
		assertThat(terminals.get(0).get("status")).isEqualTo("ACTIVE");
	}

}
