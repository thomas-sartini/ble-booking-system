package ch.hslu.blebooking.backend.resource;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * During a key rotation (BLE_TICKET_NEXT_* set, docs/api/ble-protocol.md §15.3) the provisioning bundle contains the
 * current key first and then the next key.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ProvisioningBundleNextKeyIT {

	private static final KeyPair NEXT = P256.generateKeyPair();

	@DynamicPropertySource
	static void nextKey(DynamicPropertyRegistry registry) {
		registry.add("app.ble.ticket.next-private-key", () -> BleTestKeys.pkcs8Pem(NEXT));
		registry.add("app.ble.ticket.next-kid", () -> "tk-next");
	}

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	@Test
	void bundleContainsCurrentAndNextKey() throws Exception {
		TestData data = new TestData(jdbc);
		data.deleteAll();
		long resource = data.resource("Locker 1", null, "MOBILE", "1.00", "ACTIVE", "Building A");
		MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

		mvc.perform(post("/admin/terminals")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwt.token(secret, "ADMIN", new TestData(jdbc).roleUserId("ADMIN")))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"resourceId\":" + resource + ",\"publicKey\":\"" + BleTestKeys.randomPublicKeyB64u() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.backendKeys", hasSize(2)))
			.andExpect(jsonPath("$.backendKeys[0].kid").value("tk-test"))
			.andExpect(jsonPath("$.backendKeys[0].publicKey").value(BleTestKeys.TEST_PUBLIC_KEY))
			.andExpect(jsonPath("$.backendKeys[1].kid").value("tk-next"))
			.andExpect(jsonPath("$.backendKeys[1].publicKey")
				.value(P256.encodePublicKeyB64u((ECPublicKey) NEXT.getPublic())));
	}

}
