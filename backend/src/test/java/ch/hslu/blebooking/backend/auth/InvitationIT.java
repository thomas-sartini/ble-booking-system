package ch.hslu.blebooking.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;

/**
 * Invitations (FR-01.01): create, list, revoke, look up and accept. The mail service is a mock, so the test reads the
 * token from the mail the backend would send. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class InvitationIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoBean
	private MailService mail;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private TestData data;
	private long admin;
	private String adminAuth;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		admin = data.user("admin", "ADMIN");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));
		AccountTestSupport.mailSucceeds(mail);
	}

	@Test
	void createSendsAMailWithALinkAndStoresOnlyTheHash() throws Exception {
		long id = invite("New.Person@Example.com", "STAFF")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.email").value("new.person@example.com"))
			.andExpect(jsonPath("$.role").value("STAFF"))
						.andExpect(jsonPath("$.token").doesNotExist())
			.andReturn().getResponse().getContentAsString().transform(b -> ((Number) JsonPath.read(b, "$.id")).longValue());

		MailMessage message = AccountTestSupport.sentOnce(mail);
		assertThat(message.kind()).isEqualTo("INVITATION");
		assertThat(message.to()).isEqualTo("new.person@example.com");
		assertThat(message.body()).contains("http://localhost:5173/register?token=");
		String token = AccountTestSupport.tokenOf(message);
		assertThat(token).hasSize(43);  // 32 bytes, Base64URL without padding

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM invitation WHERE id = ?", id);
		assertThat(row.get("token_hash")).isNotEqualTo(token).asString().hasSize(64);
		assertThat(row.values()).noneMatch(v -> token.equals(v));
		Instant created = ((java.sql.Timestamp) row.get("created_at")).toInstant();
		Instant expires = ((java.sql.Timestamp) row.get("expires_at")).toInstant();
		assertThat(Duration.between(created, expires)).isBetween(Duration.ofHours(72).minusSeconds(30),
				Duration.ofHours(72).plusSeconds(30));
		assertThat(row.get("created_by_user_id")).isEqualTo(admin);
	}

	@Test
	void theTokenIsNeverPersistedInTheEventPublicationRegistry() throws Exception {
		invite("registry@example.com", "STUDENT").andExpect(status().isCreated());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		assertThat(jdbc.queryForObject("""
				SELECT COUNT(*) FROM event_publication
				WHERE serialized_event LIKE ? OR serialized_event LIKE '%register?token%'
				   OR serialized_event LIKE '%reset-password?token%' OR serialized_event LIKE '%registry@example.com%'
				""", Integer.class, "%" + token + "%")).isZero();
	}

	@Test
	void tokensAreRandom() throws Exception {
		invite("a@example.com", "STUDENT").andExpect(status().isCreated());
		invite("b@example.com", "STUDENT").andExpect(status().isCreated());
		List<MailMessage> sent = AccountTestSupport.sent(mail, 2);
		assertThat(AccountTestSupport.tokenOf(sent.get(0))).isNotEqualTo(AccountTestSupport.tokenOf(sent.get(1)));
	}

	@Test
	void inviteForARegisteredEmailIs409AndSendsNothing() throws Exception {
		data.user("taken", "STUDENT");
		invite("TAKEN@test.com", "STUDENT")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("USER_EXISTS"));
		AccountTestSupport.noMail(mail);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isZero();
	}

	@Test
	void invalidRequestsAre400() throws Exception {
		invite("not-an-email", "STUDENT").andExpect(status().isBadRequest());
		invite("ok@example.com", "WIZARD").andExpect(status().isBadRequest());
		mvc.perform(post("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"ok@example.com\"}"))
			.andExpect(status().isBadRequest());
	}

	@Test
	void onlyAdminsManageInvitations() throws Exception {
		String student = "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(data.user("sam", "STUDENT")));
		for (var request : List.of(
				post("/admin/invitations").contentType(MediaType.APPLICATION_JSON)
					.content("{\"email\":\"x@example.com\",\"role\":\"STUDENT\"}"),
				get("/admin/invitations"), delete("/admin/invitations/1"))) {
			mvc.perform(request.header(HttpHeaders.AUTHORIZATION, student)).andExpect(status().isForbidden());
		}
		mvc.perform(get("/admin/invitations")).andExpect(status().isUnauthorized());
		AccountTestSupport.noMail(mail);
	}

	@Test
	void listShowsOnlyOpenInvitationsNewestFirstWithPaging() throws Exception {
		long first = createdId(invite("first@example.com", "STUDENT"));
		long expired = createdId(invite("expired@example.com", "STUDENT"));
		long revoked = createdId(invite("revoked@example.com", "STUDENT"));
		long used = createdId(invite("used@example.com", "STUDENT"));
		long last = createdId(invite("last@example.com", "ADMIN"));
		jdbc.update("UPDATE invitation SET expires_at = NOW() - INTERVAL '1 minute' WHERE id = ?", expired);
		jdbc.update("UPDATE invitation SET revoked_at = NOW() WHERE id = ?", revoked);
		jdbc.update("UPDATE invitation SET used_at = NOW() WHERE id = ?", used);
		jdbc.update("UPDATE invitation SET created_at = NOW() - INTERVAL '1 hour' WHERE id = ?", first);

		mvc.perform(get("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.items[*].id", contains((int) last, (int) first)))
			.andExpect(jsonPath("$.items[0].email").value("last@example.com"))
			.andExpect(jsonPath("$.items[0].role").value("ADMIN"))
			.andExpect(jsonPath("$.items[0].expiresAt").exists())
			.andExpect(jsonPath("$.items[0].token").doesNotExist())
			.andExpect(jsonPath("$.items[0].tokenHash").doesNotExist());
		mvc.perform(get("/admin/invitations?page=1&size=1").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].id").value((int) first))
			.andExpect(jsonPath("$.total").value(2));
		mvc.perform(get("/admin/invitations?size=0").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isBadRequest());
	}

	@Test
	void revokeMakesTheLinkInvalid() throws Exception {
		long id = createdId(invite("r@example.com", "STUDENT"));
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		mvc.perform(delete("/admin/invitations/" + id).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isNoContent());

		describe(token).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("INVITATION_INVALID"));
		accept(token, "ruser", "Ria", "Revoked", "long-enough-password").andExpect(status().isGone());
		mvc.perform(delete("/admin/invitations/" + id).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isNotFound());
		mvc.perform(delete("/admin/invitations/999999").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isNotFound());
	}

	@Test
	void describeShowsEmailAndRoleWithoutLogin() throws Exception {
		invite("info@example.com", "STAFF").andExpect(status().isCreated());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		describe(token).andExpect(status().isOk())
			.andExpect(jsonPath("$.email").value("info@example.com"))
			.andExpect(jsonPath("$.role").value("STAFF"));
		describe("unknown-token").andExpect(status().isGone())
			.andExpect(jsonPath("$.code").value("INVITATION_INVALID"));
	}

	@Test
	void acceptCreatesTheUserWithTheRoleOfTheInvitationAndUsesTheTokenUp() throws Exception {
		invite("neu@example.com", "STAFF").andExpect(status().isCreated());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		accept(token, "neu", "Nina", "Neu", "correct-horse-battery").andExpect(status().isCreated())
			.andExpect(jsonPath("$.email").value("neu@example.com"))
			.andExpect(jsonPath("$.username").value("neu"))
			.andExpect(jsonPath("$.role").value("STAFF"))
			.andExpect(jsonPath("$.passwordHash").doesNotExist());

		assertThat(jdbc.queryForMap("SELECT role, status, first_name, last_name FROM \"user\" WHERE username = 'neu'"))
			.containsEntry("role", "STAFF").containsEntry("status", "ACTIVE")
			.containsEntry("first_name", "Nina").containsEntry("last_name", "Neu");
		assertThat(jdbc.queryForObject("SELECT password_hash FROM \"user\" WHERE username = 'neu'", String.class))
			.startsWith("$argon2").doesNotContain("correct-horse-battery");
		mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"identifier\":\"neu\",\"password\":\"correct-horse-battery\"}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("STAFF"));

		// once only
		accept(token, "other", "Ola", "Other", "correct-horse-battery").andExpect(status().isGone())
			.andExpect(jsonPath("$.code").value("INVITATION_INVALID"));
		describe(token).andExpect(status().isGone());
	}

	@Test
	void expiredInvitationIs410() throws Exception {
		long id = createdId(invite("late@example.com", "STUDENT"));
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		jdbc.update("UPDATE invitation SET expires_at = NOW() - INTERVAL '1 second' WHERE id = ?", id);

		describe(token).andExpect(status().isGone());
		accept(token, "late", "Lena", "Late", "correct-horse-battery").andExpect(status().isGone())
			.andExpect(jsonPath("$.code").value("INVITATION_INVALID"));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM \"user\" WHERE username = 'late'", Integer.class)).isZero();
	}

	@Test
	void acceptRejectsATakenUsernameAndInvalidInputAndKeepsTheInvitation() throws Exception {
		data.user("taken", "STUDENT");
		invite("u@example.com", "STUDENT").andExpect(status().isCreated());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		accept(token, "TAKEN", "Uma", "User", "correct-horse-battery").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("USER_EXISTS"));
		accept(token, "uma", "Uma", "User", "short").andExpect(status().isBadRequest());
		accept(token, "u m", "Uma", "User", "correct-horse-battery").andExpect(status().isBadRequest());
		accept(token, "uma", " ", "User", "correct-horse-battery").andExpect(status().isBadRequest());

		accept(token, "uma", "Uma", "User", "correct-horse-battery").andExpect(status().isCreated());
	}

	@Test
	void inviteAgainReplacesTheEarlierInvitation() throws Exception {
		invite("again@example.com", "STUDENT").andExpect(status().isCreated());
		String oldToken = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		invite("AGAIN@example.com", "STAFF").andExpect(status().isCreated());
		String newToken = AccountTestSupport.tokenOf(AccountTestSupport.sent(mail, 2).get(1));

		describe(oldToken).andExpect(status().isGone());
		describe(newToken).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("STAFF"));
		mvc.perform(get("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void aFailedMailKeepsTheInvitationAndTheAnswerDoesNotWaitForIt() throws Exception {
		when(mail.send(any())).thenAnswer(inv -> {
			Thread.sleep(1500);
			return false;
		});

		long start = System.nanoTime();
		invite("nomail@example.com", "STUDENT").andExpect(status().isCreated())
			.andExpect(jsonPath("$.mailSent").doesNotExist());
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1000));

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isEqualTo(1);
		AccountTestSupport.sentOnce(mail);
	}

	@Test
	void noMailGoesOutWhenTheTransactionRollsBack() throws Exception {
		// the audit insert fails inside the transaction, after the invitation was saved
		jdbc.execute("ALTER TABLE audit_log ADD CONSTRAINT chk_test_block CHECK (action <> 'INVITATION_CREATED') NOT VALID");
		try {
			invite("rollback@example.com", "STUDENT").andExpect(status().is5xxServerError());
		}
		finally {
			jdbc.execute("ALTER TABLE audit_log DROP CONSTRAINT chk_test_block");
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isZero();
		AccountTestSupport.noMail(mail);
	}

	@Test
	void auditLogRecordsCreateRevokeAndAcceptWithoutTokensOrAddresses() throws Exception {
		long revoked = createdId(invite("gone@example.com", "STUDENT"));
		AccountTestSupport.sentOnce(mail);
		invite("join@example.com", "STAFF").andExpect(status().isCreated());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sent(mail, 2).get(1));
		mvc.perform(delete("/admin/invitations/" + revoked).header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(status().isNoContent());
		accept(token, "joiner", "Jo", "Iner", "correct-horse-battery").andExpect(status().isCreated());
		long joiner = jdbc.queryForObject("SELECT id FROM \"user\" WHERE username = 'joiner'", Long.class);

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT * FROM audit_log WHERE target_entity = 'INVITATION' ORDER BY id");
		assertThat(rows).extracting(r -> r.get("action")).containsExactly("INVITATION_CREATED",
				"INVITATION_CREATED", "INVITATION_REVOKED", "INVITATION_ACCEPTED");
		assertThat(rows.get(0).get("actor_user_id")).isEqualTo(admin);
		assertThat(rows.get(2).get("actor_user_id")).isEqualTo(admin);
		assertThat(rows.get(3).get("actor_user_id")).isEqualTo(joiner);
		assertThat(rows).allSatisfy(r -> {
			assertThat(r.get("outcome")).isEqualTo("SUCCESS");
			assertThat(r.get("details").toString()).doesNotContain(token).doesNotContain("@");
		});
	}

	// ---- helpers ----

	private ResultActions invite(String email, String role) throws Exception {
		return mvc.perform(post("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\":\"" + email + "\",\"role\":\"" + role + "\"}"));
	}

	private long createdId(ResultActions created) throws Exception {
		String body = created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$.id")).longValue();
	}

	private ResultActions describe(String token) throws Exception {
		return mvc.perform(get("/invitations/" + token));
	}

	private ResultActions accept(String token, String username, String first, String last, String password)
			throws Exception {
		return mvc.perform(post("/invitations/" + token + "/accept").contentType(MediaType.APPLICATION_JSON)
			.content("{\"username\":\"" + username + "\",\"firstName\":\"" + first + "\",\"lastName\":\"" + last
					+ "\",\"password\":\"" + password + "\"}"));
	}

}
