package ch.hslu.blebooking.backend.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * Provider brevo that cannot be reached (nothing listens on port 1): the invitation stays, the answer says
 * {@code mailSent=false}, MAIL_FAILED is audited and neither log nor audit log contain the address or the token.
 */
@SpringBootTest(properties = {
		"app.mail.enabled=true",
		"app.mail.provider=brevo",
		"app.mail.brevo.api-key=test-key-not-real",
		"app.mail.brevo.url=http://localhost:1/v3/smtp/email" })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class MailFailureAuditIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private String adminAuth;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		TestData data = new TestData(jdbc);
		data.deleteAll();
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(data.user("admin", "ADMIN")));
	}

	@Test
	void aFailedMailIsLoggedAndAuditedWithoutContentAndDoesNotRollBack(CapturedOutput output) throws Exception {
		mvc.perform(post("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"secret.invitee@example.com\",\"role\":\"STUDENT\"}"))
			.andExpect(status().isCreated());

		// the mail is sent asynchronously after the commit
		await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
				"SELECT COUNT(*) FROM audit_log WHERE action = 'MAIL_FAILED'", Integer.class) == 1);

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isEqualTo(1);
		Map<String, Object> entry = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'MAIL_FAILED'");
		assertThat(entry).containsEntry("target_entity", "MAIL").containsEntry("outcome", "FAILURE");
		assertThat(entry.get("actor_user_id")).isNull();
		String details = entry.get("details").toString();
		assertThat(details).contains("INVITATION", "brevo", "MailTransportException");
		assertThat(details).doesNotContain("secret.invitee").doesNotContain("token").doesNotContain("test-key-not-real");

		String tokenHash = jdbc.queryForObject("SELECT token_hash FROM invitation", String.class);
		assertThat(output.getAll()).contains("Could not send INVITATION mail via BREVO")
			.doesNotContain("secret.invitee").doesNotContain("test-key-not-real").doesNotContain("register?token=");
		assertThat(details).doesNotContain(tokenHash);
	}

}
