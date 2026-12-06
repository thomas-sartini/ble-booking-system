package ch.hslu.blebooking.backend.notification.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Registers {@link MailProperties} and the Brevo client.
 */
@Configuration
@EnableConfigurationProperties(MailProperties.class)
class MailConfig {

	@Bean
	BrevoMailTransport brevoMailTransport(MailProperties properties) {
		SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
		requests.setConnectTimeout(Duration.ofSeconds(5));
		requests.setReadTimeout(Duration.ofSeconds(10));
		return new BrevoMailTransport(RestClient.builder().requestFactory(requests).build(), properties.brevo());
	}

}
