package ch.hslu.blebooking.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;

/**
 * Password reset (FR-01.05): POST /auth/password-reset and /auth/password-reset/{token}. The mail service is a mock,
 * so the test reads the token from the mail. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class PasswordResetIT {

	private static final String OLD = "old-password-123";
	private static final String NEW = "brand-new-password-456";

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@MockitoBean
	private MailService mail;

	private MockMvc mvc;
	private TestData data;
	private long bob;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		bob = data.user("bob", "STUDENT", passwordEncoder.encode(OLD));
		jdbc.update("UPDATE \"user\" SET first_name = 'Bob' WHERE id = ?", bob);
		AccountTestSupport.mailSucceeds(mail);
	}

	@Test
	void requestSendsALinkForARegisteredEmail() throws Exception {
		request("BOB@test.com").andExpect(status().isAccepted());

		MailMessage message = AccountTestSupport.sentOnce(mail);
		assertThat(message.kind()).isEqualTo("PASSWORD_RESET");
		assertThat(message.to()).isEqualTo("bob@test.com");
		assertThat(message.body()).contains("http://localhost:5173/reset-password?token=").contains("Hello Bob");
		String token = AccountTestSupport.tokenOf(message);
		assertThat(token).hasSize(43);

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM one_time_token");
		assertThat(row).containsEntry("user_id", bob).containsEntry("purpose", "PASSWORD_RESET");
		assertThat(row.get("token_hash")).isNotEqualTo(token).asString().hasSize(64);
		long minutes = jdbc.queryForObject(
				"SELECT EXTRACT(EPOCH FROM (expires_at - NOW())) / 60 FROM one_time_token", Long.class);
		assertThat(minutes).isBetween(58L, 60L);  // one hour
	}

	@Test
	void theTokenIsNeverPersistedInTheEventPublicationRegistry() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		assertThat(jdbc.queryForObject("""
				SELECT COUNT(*) FROM event_publication
				WHERE serialized_event LIKE ? OR serialized_event LIKE '%register?token%'
				   OR serialized_event LIKE '%reset-password?token%' OR serialized_event LIKE '%bob@test.com%'
				""", Integer.class, "%" + token + "%")).isZero();
	}

	@Test
	void requestAnswers202WithoutAMailForUnknownOrDeactivatedAccounts() throws Exception {
		long gone = data.user("gone", "STUDENT");
		data.userStatus(gone, "DISABLED");

		request("nobody@example.com").andExpect(status().isAccepted()).andExpect(jsonPath("$").doesNotExist());
		request("gone@test.com").andExpect(status().isAccepted());
		request("bob").andExpect(status().isAccepted());  // a username is not an email

		AccountTestSupport.noMail(mail);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM one_time_token", Integer.class)).isZero();
		mvc.perform(post("/auth/password-reset").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void aFailingMailStillAnswers202() throws Exception {
		when(mail.send(any())).thenReturn(false);
		request("bob@test.com").andExpect(status().isAccepted());
		AccountTestSupport.sentOnce(mail);
	}

	@Test
	void resetSetsThePasswordUsesTheTokenUpAndRevokesAllSessions() throws Exception {
		login("bob", OLD).andExpect(status().isOk());
		login("bob", OLD).andExpect(status().isOk());
		assertThat(activeRefreshTokens()).isEqualTo(2);
		jdbc.update("UPDATE \"user\" SET failed_attempts = 4, locked_until = NOW() + INTERVAL '1 hour' WHERE id = ?", bob);
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		reset(token, NEW).andExpect(status().isNoContent());

		assertThat(activeRefreshTokens()).isZero();
		login("bob", OLD).andExpect(status().isUnauthorized());
		login("bob", NEW).andExpect(status().isOk());  // also unlocks the account
		assertThat(jdbc.queryForObject("SELECT used_at IS NOT NULL FROM one_time_token", Boolean.class)).isTrue();
		reset(token, "another-password-789").andExpect(status().isGone())
			.andExpect(jsonPath("$.code").value("RESET_TOKEN_INVALID"));
		login("bob", NEW).andExpect(status().isOk());

		Map<String, Object> entry = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'PASSWORD_RESET'");
		assertThat(entry).containsEntry("actor_user_id", bob).containsEntry("target_entity", "USER")
			.containsEntry("target_id", bob).containsEntry("outcome", "SUCCESS");
		assertThat(entry.get("details").toString()).doesNotContain(token).doesNotContain(NEW);
	}

	@Test
	void expiredOrUnknownTokensAre410() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		jdbc.update("UPDATE one_time_token SET expires_at = NOW() - INTERVAL '1 second'");

		reset(token, NEW).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("RESET_TOKEN_INVALID"));
		reset("unknown-token", NEW).andExpect(status().isGone());
		login("bob", OLD).andExpect(status().isOk());
	}

	@Test
	void aTokenForAnInvitationOrOtherPurposeDoesNotWork() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		jdbc.update("UPDATE one_time_token SET purpose = 'SOMETHING_ELSE'");

		reset(token, NEW).andExpect(status().isGone());
	}

	@Test
	void aNewRequestInvalidatesTheEarlierLink() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String first = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		request("bob@test.com").andExpect(status().isAccepted());
		String second = AccountTestSupport.tokenOf(AccountTestSupport.sent(mail, 2).get(1));

		reset(first, NEW).andExpect(status().isGone());
		reset(second, NEW).andExpect(status().isNoContent());
	}

	@Test
	void aDeactivatedAccountCannotUseAnEarlierLink() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		data.userStatus(bob, "DISABLED");

		reset(token, NEW).andExpect(status().isGone());
		assertThat(jdbc.queryForObject("SELECT used_at IS NULL FROM one_time_token", Boolean.class)).isTrue();
	}

	@Test
	void aTooShortPasswordIs400AndKeepsTheToken() throws Exception {
		request("bob@test.com").andExpect(status().isAccepted());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		reset(token, "short").andExpect(status().isBadRequest());
		reset(token, NEW).andExpect(status().isNoContent());
	}

	// ---- helpers ----

	private ResultActions request(String email) throws Exception {
		return mvc.perform(post("/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\":\"" + email + "\"}"));
	}

	private ResultActions reset(String token, String password) throws Exception {
		return mvc.perform(post("/auth/password-reset/" + token).contentType(MediaType.APPLICATION_JSON)
			.content("{\"password\":\"" + password + "\"}"));
	}

	private ResultActions login(String identifier, String password) throws Exception {
		return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
			.content("{\"identifier\":\"" + identifier + "\",\"password\":\"" + password + "\"}"));
	}

	private long activeRefreshTokens() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND revoked_at IS NULL",
				Long.class, bob);
	}

}
