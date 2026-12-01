package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.interfaces.ECPublicKey;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class BleTicketKeysTest {

	private final KeyPair currentPair = P256.generateKeyPair();
	private final String currentPem = BleTestKeys.pkcs8Pem(currentPair);
	private final String nextPem = BleTestKeys.pkcs8Pem(P256.generateKeyPair());

	@Test
	void loadsCurrentKey() {
		BleTicketKeys keys = BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-2026-11", null, null), false);

		assertThat(keys.current().kid()).isEqualTo("tk-2026-11");
		assertThat(keys.current().publicKey().getW()).isEqualTo(((ECPublicKey) currentPair.getPublic()).getW());
		assertThat(keys.next()).isEmpty();
		assertThat(keys.all()).containsExactly(keys.current());
		assertThat(keys.find("tk-2026-11")).contains(keys.current());
		assertThat(keys.find("tk-other")).isEmpty();
	}

	@Test
	void loadsNextKeyForRotation() {
		BleTicketKeys keys = BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-1", nextPem, "tk-2"), false);

		assertThat(keys.next()).isPresent();
		assertThat(keys.all()).extracting(BleTicketKey::kid).containsExactly("tk-1", "tk-2");
		assertThat(keys.find("tk-2")).isEqualTo(keys.next());
	}

	@Test
	void failsWithoutPrivateKeyOutsideDev() {
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties("", "tk-1", null, null), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("BLE_TICKET_PRIVATE_KEY is not set");
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(null, null, null, null), false))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void devProfileUsesEphemeralKeyWithoutPrivateKey() {
		BleTicketKeys first = BleTicketKeys.load(new BleTicketKeyProperties("", "", null, null), true);
		BleTicketKeys second = BleTicketKeys.load(new BleTicketKeyProperties(null, null, null, null), true);

		assertThat(first.current().kid()).isEqualTo(BleTicketKeys.DEV_EPHEMERAL_KID);
		assertThat(first.current().publicKey().getW()).isNotEqualTo(second.current().publicKey().getW());
	}

	@Test
	void devProfileStillUsesConfiguredKey() {
		BleTicketKeys keys = BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-dev", null, null), true);
		assertThat(keys.current().publicKey().getW()).isEqualTo(((ECPublicKey) currentPair.getPublic()).getW());
	}

	@Test
	void failsWithoutKid() {
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, " ", null, null), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("BLE_TICKET_KID is not set");
	}

	@Test
	void failsWithInvalidKid() {
		for (String kid : new String[] { "TK-1", "tk_1", "tk 1", "a".repeat(33) }) {
			assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, kid, null, null), false))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("BLE_TICKET_KID is invalid");
		}
	}

	@Test
	void failsWithInvalidKeyWithoutLeakingIt() {
		String broken = "-----BEGIN PRIVATE KEY-----\nc2VjcmV0LXZhbHVl\n-----END PRIVATE KEY-----";
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(broken, "tk-1", null, null), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("BLE_TICKET_PRIVATE_KEY is invalid")
			.hasMessageNotContaining("c2VjcmV0LXZhbHVl");
	}

	@Test
	void failsWithHalfNextConfig() {
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-1", nextPem, ""), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("together");
		assertThatThrownBy(() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-1", "", "tk-2"), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("together");
	}

	@Test
	void failsWhenNextEqualsCurrent() {
		assertThatThrownBy(
				() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-1", nextPem, "tk-1"), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("kid");
		assertThatThrownBy(
				() -> BleTicketKeys.load(new BleTicketKeyProperties(currentPem, "tk-1", currentPem, "tk-2"), false))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("differ");
	}

	@Test
	void toStringNeverContainsKeyMaterial() {
		BleTicketKeyProperties properties = new BleTicketKeyProperties(currentPem, "tk-1", nextPem, "tk-2");
		BleTicketKeys keys = BleTicketKeys.load(properties, false);

		assertThat(properties.toString()).doesNotContain("PRIVATE").contains("tk-1");
		assertThat(keys.current().toString()).isEqualTo("BleTicketKey[kid=tk-1]");
		assertThat(keys.toString()).doesNotContain("PRIVATE");
	}

	// ------------------------------------------------------------ startup behaviour in a Spring context

	private final ApplicationContextRunner context = new ApplicationContextRunner()
		.withUserConfiguration(BleTicketKeysConfig.class);

	@Test
	void contextFailsToStartWithoutKey() {
		context.run(started -> assertThat(started).hasFailed()
			.getFailure()
			.rootCause()
			.hasMessageContaining("BLE_TICKET_PRIVATE_KEY is not set"));
	}

	@Test
	void contextStartsWithEphemeralKeyInDevProfile() {
		context.withPropertyValues("spring.profiles.active=dev")
			.run(started -> assertThat(started).hasNotFailed()
				.getBean(BleTicketKeys.class)
				.extracting(keys -> keys.current().kid())
				.isEqualTo(BleTicketKeys.DEV_EPHEMERAL_KID));
	}

	@Test
	void contextStartsWithConfiguredKey() {
		String singleLine = currentPem.strip().replace("\n", "\\n");
		context.withPropertyValues("app.ble.ticket.private-key=" + singleLine, "app.ble.ticket.kid=tk-1")
			.run(started -> assertThat(started).hasNotFailed()
				.getBean(BleTicketKeys.class)
				.extracting(keys -> keys.current().kid())
				.isEqualTo("tk-1"));
	}

}
