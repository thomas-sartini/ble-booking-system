package ch.hslu.blebooking.backend.common.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Loads the backend ticket signing keys at startup. Without {@code BLE_TICKET_PRIVATE_KEY} the application context
 * fails to start, except in the dev profile (random key for the run, with a warning). The test profile sets a fixed
 * test key in {@code application-test.properties}.
 */
@Configuration
@EnableConfigurationProperties(BleTicketKeyProperties.class)
class BleTicketKeysConfig {

	@Bean
	BleTicketKeys bleTicketKeys(BleTicketKeyProperties properties, Environment environment) {
		return BleTicketKeys.load(properties, environment.matchesProfiles("dev"));
	}

}
