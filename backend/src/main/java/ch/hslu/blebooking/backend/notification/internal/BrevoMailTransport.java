package ch.hslu.blebooking.backend.notification.internal;

import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import ch.hslu.blebooking.backend.notification.MailMessage;

/**
 * Provider {@code brevo}: POST to the transactional email API (https://api.brevo.com/v3/smtp/email) with the API key
 * in the {@code api-key} header. A non-2xx answer or an unreachable server is a {@link MailTransportException}
 * that carries only the HTTP status: Brevo's error body can repeat the recipient and is never logged.
 */
class BrevoMailTransport implements MailTransport {

	static final String SENDER_NAME = "BLE Booking";

	private final RestClient client;
	private final MailProperties.Brevo settings;

	BrevoMailTransport(RestClient client, MailProperties.Brevo settings) {
		this.client = client;
		this.settings = settings;
	}

	@Override
	public void send(MailMessage message, String from) {
		String apiKey = settings.apiKey();
		if (apiKey == null || apiKey.isBlank()) {
			throw new IllegalStateException("no Brevo API key configured (BREVO_API_KEY)");
		}
		Map<String, Object> body = Map.of(
				"sender", Map.of("name", SENDER_NAME, "email", from),
				"to", List.of(Map.of("email", message.to())),
				"subject", message.subject(),
				"textContent", message.body());
		try {
			client.post()
				.uri(settings.url())
				.header("api-key", apiKey)
				.contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.APPLICATION_JSON)
				.body(body)
				.retrieve()
				.toBodilessEntity();
		}
		catch (RestClientResponseException e) {
			throw new MailTransportException("Brevo answered with an error", e.getStatusCode().value());
		}
		catch (RestClientException e) {
			throw new MailTransportException("Brevo is not reachable", null);
		}
	}

}
