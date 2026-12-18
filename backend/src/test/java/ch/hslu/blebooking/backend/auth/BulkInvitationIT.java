package ch.hslu.blebooking.backend.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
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

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;
import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;

/**
 * Bulk invitations (FR-01.01): many rows in one request, each checked and invited on its own. The mail service is a
 * mock. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class BulkInvitationIT {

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
	void everyRowIsInvitedOrFailsOnItsOwnAndTheAnswerTellsWhichIsWhich() throws Exception {
		data.user("taken", "STUDENT");   // taken@test.com is registered
		bulk(row("anna@example.com", "STUDENT"),
				row("  Ben@Example.com ", "staff"),          // trimmed, lower case, role in any case
				row("not-an-email", "STUDENT"),
				row("cara@example.com", "WIZARD"),
				row("ANNA@example.com", "ADMIN"),            // same address as row 1
				row("taken@test.com", "STUDENT"),
				row("", ""),
				row("dora@example.com", "ADMIN"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.created").value(3))
			.andExpect(jsonPath("$.failed").value(5))
			.andExpect(jsonPath("$.rows.length()").value(8))
			.andExpect(jsonPath("$.rows[0].position").value(1))
			.andExpect(jsonPath("$.rows[0].status").value("CREATED"))
			.andExpect(jsonPath("$.rows[0].email").value("anna@example.com"))
			.andExpect(jsonPath("$.rows[0].role").value("STUDENT"))
			.andExpect(jsonPath("$.rows[0].message").doesNotExist())
			.andExpect(jsonPath("$.rows[1].status").value("CREATED"))
			.andExpect(jsonPath("$.rows[1].email").value("ben@example.com"))
			.andExpect(jsonPath("$.rows[1].role").value("STAFF"))
			.andExpect(jsonPath("$.rows[2].status").value("INVALID"))
			.andExpect(jsonPath("$.rows[2].message").value("The email address is not valid."))
			.andExpect(jsonPath("$.rows[3].status").value("INVALID"))
			.andExpect(jsonPath("$.rows[3].role").doesNotExist())
			.andExpect(jsonPath("$.rows[3].message").value("The role must be STUDENT, STAFF or ADMIN."))
			.andExpect(jsonPath("$.rows[4].status").value("DUPLICATE"))
			.andExpect(jsonPath("$.rows[5].status").value("USER_EXISTS"))
			.andExpect(jsonPath("$.rows[6].status").value("INVALID"))
			.andExpect(jsonPath("$.rows[6].message")
				.value("The email address is not valid. The role must be STUDENT, STAFF or ADMIN."))
			.andExpect(jsonPath("$.rows[7].status").value("CREATED"));

		List<MailMessage> mails = AccountTestSupport.sent(mail, 3);
		assertThat(mails).extracting(MailMessage::to)
			.containsExactlyInAnyOrder("anna@example.com", "ben@example.com", "dora@example.com");
		assertThat(mails).allSatisfy(m -> assertThat(AccountTestSupport.tokenOf(m)).hasSize(43));
		assertThat(jdbc.queryForList("SELECT email, role FROM invitation ORDER BY email"))
			.extracting(r -> r.get("email") + ":" + r.get("role"))
			.containsExactly("anna@example.com:STUDENT", "ben@example.com:STAFF", "dora@example.com:ADMIN");
	}

	@Test
	void anInvitationFromTheListCanBeAccepted() throws Exception {
		bulk(row("joiner@example.com", "STAFF")).andExpect(status().isOk());
		String token = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));

		mvc.perform(post("/invitations/" + token + "/accept").contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"joiner\",\"firstName\":\"Jo\",\"lastName\":\"Iner\","
						+ "\"password\":\"correct-horse-battery\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("STAFF"));
	}

	@Test
	void uploadingTheSameListAgainReplacesTheEarlierInvitations() throws Exception {
		bulk(row("again@example.com", "STUDENT")).andExpect(jsonPath("$.created").value(1));
		String oldToken = AccountTestSupport.tokenOf(AccountTestSupport.sentOnce(mail));
		bulk(row("again@example.com", "STAFF")).andExpect(jsonPath("$.created").value(1));
		String newToken = AccountTestSupport.tokenOf(AccountTestSupport.sent(mail, 2).get(1));

		mvc.perform(get("/invitations/" + oldToken)).andExpect(status().isGone());
		mvc.perform(get("/invitations/" + newToken)).andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("STAFF"));
		mvc.perform(get("/admin/invitations").header(HttpHeaders.AUTHORIZATION, adminAuth))
			.andExpect(jsonPath("$.total").value(1));
	}

	@Test
	void theLimitIsTwoHundredRowsAndAFullListWorks() throws Exception {
		List<String> rows = new ArrayList<>();
		for (int i = 0; i < 200; i++) {
			rows.add(row("user" + i + "@example.com", "STUDENT"));
		}
		bulk(rows.toArray(String[]::new)).andExpect(status().isOk()).andExpect(jsonPath("$.created").value(200));
		AccountTestSupport.sent(mail, 200);

		rows.add(row("one-too-many@example.com", "STUDENT"));
		bulk(rows.toArray(String[]::new)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isEqualTo(200);
	}

	@Test
	void anEmptyOrMalformedRequestIs400AndInvitesNobody() throws Exception {
		postJson("{\"invitations\":[]}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
		postJson("{}").andExpect(status().isBadRequest());
		postJson("{\"invitations\":[null]}").andExpect(status().isBadRequest());
		postJson("not json").andExpect(status().isBadRequest());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isZero();
		AccountTestSupport.noMail(mail);
	}

	@Test
	void rowsWithoutAddressOrRoleFailAndDoNotCrash() throws Exception {
		postJson("{\"invitations\":[{},{\"email\":null,\"role\":null},{\"email\":\"" + "x".repeat(250)
				+ "@example.com\",\"role\":\"STUDENT\"}]}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.created").value(0))
			.andExpect(jsonPath("$.rows.length()").value(3))
			.andExpect(jsonPath("$.rows[0].status").value("INVALID"))
			.andExpect(jsonPath("$.rows[1].status").value("INVALID"))
			.andExpect(jsonPath("$.rows[2].status").value("INVALID"));
		AccountTestSupport.noMail(mail);
	}

	@Test
	void onlyAdminsMayInviteInBulk() throws Exception {
		String student = "Bearer " + TestJwt.token(secret, "STUDENT", String.valueOf(data.user("sam", "STUDENT")));
		String staff = "Bearer " + TestJwt.token(secret, "STAFF", String.valueOf(data.user("stu", "STAFF")));
		for (String auth : List.of(student, staff)) {
			mvc.perform(post("/admin/invitations/bulk").header(HttpHeaders.AUTHORIZATION, auth)
					.contentType(MediaType.APPLICATION_JSON).content(body(row("x@example.com", "STUDENT"))))
				.andExpect(status().isForbidden());
		}
		mvc.perform(post("/admin/invitations/bulk").contentType(MediaType.APPLICATION_JSON)
				.content(body(row("x@example.com", "STUDENT"))))
			.andExpect(status().isUnauthorized());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invitation", Integer.class)).isZero();
		AccountTestSupport.noMail(mail);
	}

	@Test
	void auditLogHasOneEntryPerInvitationAndOneSummaryWithoutAddresses() throws Exception {
		bulk(row("a@example.com", "STUDENT"), row("b@example.com", "STUDENT"), row("broken", "STUDENT"))
			.andExpect(status().isOk());

		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT * FROM audit_log WHERE target_entity = 'INVITATION' ORDER BY id");
		assertThat(rows).extracting(r -> r.get("action")).containsExactly("INVITATION_CREATED",
				"INVITATION_CREATED", "INVITATIONS_BULK_CREATED");
		Map<String, Object> summary = rows.get(2);
		assertThat(summary.get("actor_user_id")).isEqualTo(admin);
		assertThat(summary.get("outcome")).isEqualTo("SUCCESS");
		assertThat(summary.get("details").toString()).contains("\"rows\": 3", "\"created\": 2", "\"failed\": 1")
			.doesNotContain("@");
	}

	// ---- helpers ----

	private static String row(String email, String role) {
		return "{\"email\":\"" + email + "\",\"role\":\"" + role + "\"}";
	}

	private static String body(String... rows) {
		return "{\"invitations\":[" + String.join(",", rows) + "]}";
	}

	private ResultActions bulk(String... rows) throws Exception {
		return postJson(body(rows));
	}

	private ResultActions postJson(String json) throws Exception {
		return mvc.perform(post("/admin/invitations/bulk").header(HttpHeaders.AUTHORIZATION, adminAuth)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json));
	}

}
