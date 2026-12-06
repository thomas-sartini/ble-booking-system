package ch.hslu.blebooking.backend.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.internal.MailTransport.MailTransportException;

/**
 * The Brevo request: URL, api-key header and JSON body; errors carry the HTTP status but no address or content.
 */
class BrevoMailTransportTest {

	private static final String URL = "https://api.brevo.com/v3/smtp/email";
	private static final MailMessage MAIL = new MailMessage("INVITATION", "invitee@example.com", "Hello subject",
			"secret body with https://web/register?token=SECRET");

	private MockRestServiceServer server;
	private BrevoMailTransport transport;

	@BeforeEach
	void setUp() {
		RestClient.Builder builder = RestClient.builder();
		server = MockRestServiceServer.bindTo(builder).build();
		transport = new BrevoMailTransport(builder.build(), new MailProperties.Brevo("test-api-key", URL));
	}

	@Test
	void postsTheMailToBrevoWithTheApiKey() {
		server.expect(requestTo(URL))
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("api-key", "test-api-key"))
			.andExpect(header("Content-Type", MediaType.APPLICATION_JSON_VALUE))
			.andExpect(jsonPath("$.sender.email").value("no-reply@ble.test"))
			.andExpect(jsonPath("$.sender.name").value("BLE Booking"))
			.andExpect(jsonPath("$.to[0].email").value("invitee@example.com"))
			.andExpect(jsonPath("$.subject").value("Hello subject"))
			.andExpect(jsonPath("$.textContent").value(MAIL.body()))
			.andRespond(withSuccess("{\"messageId\":\"<1@brevo>\"}", MediaType.APPLICATION_JSON));

		transport.send(MAIL, "no-reply@ble.test");

		server.verify();
	}

	@Test
	void anErrorAnswerBecomesAnExceptionWithOnlyTheStatus() {
		server.expect(requestTo(URL))
			.andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
				.body("{\"message\":\"invitee@example.com rejected\"}"));

		assertThatThrownBy(() -> transport.send(MAIL, "no-reply@ble.test"))
			.isInstanceOfSatisfying(MailTransportException.class, e -> {
				assertThat(e.httpStatus()).isEqualTo(401);
				assertThat(e.getMessage()).doesNotContain("invitee@example.com").doesNotContain("SECRET");
			});
	}

	@Test
	void withoutApiKeyNothingIsSent() {
		BrevoMailTransport noKey = new BrevoMailTransport(RestClient.builder().build(),
				new MailProperties.Brevo("", URL));

		assertThatThrownBy(() -> noKey.send(MAIL, "no-reply@ble.test"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("BREVO_API_KEY");
	}

	@Test
	void theMessageNeverShowsItsContent() {
		assertThat(MAIL.toString()).isEqualTo("MailMessage[kind=INVITATION]");
	}

}
