package ch.hslu.blebooking.backend.common.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The application clock (UTC). Code that needs the current time for rules or signed timestamps takes this bean, so
 * tests can replace it with a controllable clock.
 */
@Configuration
class ClockConfig {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

}
