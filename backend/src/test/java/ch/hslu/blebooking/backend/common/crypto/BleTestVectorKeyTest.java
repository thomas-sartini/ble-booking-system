package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;

/**
 * The backend tests use the shared test-vector key ({@code kid tk-test}, docs/api/ble-protocol.md §17), both in
 * {@link BleTestKeys} and in {@code application-test.properties}.
 */
class BleTestVectorKeyTest {

	private static final String EXPECTED_PUBLIC_KEY =
			"BP6BvafMTBsL77mYysN7OZ3Jokdup2hYSQBeB9bSO78TwTKM47FgtTK2sLpZwcYMArZf6CFu1-XYM2PdhMl9eKU";

	@Test
	void testKeyHasTheTestVectorPublicKey() {
		BleTicketKey key = BleTestKeys.testKey();

		assertThat(key.kid()).isEqualTo("tk-test");
		assertThat(key.publicKeyB64u()).isEqualTo(EXPECTED_PUBLIC_KEY).isEqualTo(BleTestKeys.TEST_PUBLIC_KEY);
	}

	@Test
	void applicationTestPropertiesUseTheTestVectorKey() throws Exception {
		Properties properties = new Properties();
		try (InputStream in = getClass().getResourceAsStream("/application-test.properties")) {
			properties.load(in);
		}

		BleTicketKeys keys = BleTicketKeys.load(new BleTicketKeyProperties(
				properties.getProperty("app.ble.ticket.private-key"), properties.getProperty("app.ble.ticket.kid"),
				properties.getProperty("app.ble.ticket.next-private-key"),
				properties.getProperty("app.ble.ticket.next-kid")), false);

		assertThat(keys.current().kid()).isEqualTo("tk-test");
		assertThat(keys.current().publicKeyB64u()).isEqualTo(EXPECTED_PUBLIC_KEY);
		assertThat(keys.next()).isEmpty();
	}

}
