package ch.hslu.blebooking.backend.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * Account management (FR-01.03): GET and PATCH /admin/users. No @Transactional, so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class UserAdminIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;
	private TestData data;
	private long admin;
	private long alice;
	private long bob;
	private long carol;
	private String adminAuth;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
		data = new TestData(jdbc);
		data.deleteAll();
		admin = data.user("admin", "ADMIN");
		alice = data.user("alice", "STUDENT");
		bob = data.user("bob", "STAFF", passwordEncoder.encode("bobs-password-1"));
		carol = data.user("carol", "STUDENT");
		jdbc.update("UPDATE \"user\" SET first_name = 'Alice', last_name = 'Anderson' WHERE id = ?", alice);
		jdbc.update("UPDATE \"user\" SET first_name = 'Bob', last_name = 'Baker' WHERE id = ?", bob);
		jdbc.update("UPDATE \"user\" SET first_name = 'Carol', last_name = 'Smith_100%' WHERE id = ?", carol);
		jdbc.update("UPDATE \"user\" SET first_name = 'Ada', last_name = 'Admin' WHERE id = ?", admin);
		data.userStatus(carol, "DISABLED");
		adminAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin));
	}

	@Test
	void listsUsersSortedByNameWithoutSecrets() throws Exception {
		list().andExpect(status().isOk())
			.andExpect(jsonPath("$.total").value(4))
			.andExpect(jsonPath("$.items[*].username", contains("admin", "alice", "bob", "carol")))
			.andExpect(jsonPath("$.items[1].email").value("alice@test.com"))
			.andExpect(jsonPath("$.items[1].firstName").value("Alice"))
			.andExpect(jsonPath("$.items[1].lastName").value("Anderson"))
			.andExpect(jsonPath("$.items[1].role").value("STUDENT"))
			.andExpect(jsonPath("$.items[1].status").value("ACTIVE"))
			.andExpect(jsonPath("$.items[1].createdAt").exists())
			.andExpect(jsonPath("$.items[2].passwordHash").doesNotExist())
			.andExpect(jsonPath("$.items[3].status").value("DEACTIVATED"));
	}

	@Test
	void filtersByRoleStatusAndSearch() throws Exception {
		list("role", "STUDENT").andExpect(jsonPath("$.items[*].username", contains("alice", "carol")));
		list("status", "DEACTIVATED").andExpect(jsonPath("$.items[*].username", contains("carol")));
		list("status", "ACTIVE", "role", "STUDENT").andExpect(jsonPath("$.items[*].username", contains("alice")));
		list("q", "BAKER").andExpect(jsonPath("$.items[*].username", contains("bob")));
		list("q", "alice@test").andExpect(jsonPath("$.items[*].username", contains("alice")));
		list("q", "  carol ").andExpect(jsonPath("$.items[*].username", contains("carol")));
		list("q", "_100%").andExpect(jsonPath("$.items[*].username", contains("carol")));
		list("q", "%").andExpect(jsonPath("$.total").value(1));  // "%" is text, not a wildcard
		list("q", "nobody").andExpect(jsonPath("$.items", hasSize(0)));
		list("role", "WIZARD").andExpect(status().isBadRequest());
	}

	@Test
	void pagesTheList() throws Exception {
		list("size", "3").andExpect(jsonPath("$.items", hasSize(3))).andExpect(jsonPath("$.total").value(4));
		list("size", "3", "page", "1").andExpect(jsonPath("$.items[*].username", contains("carol")));
		list("size", "101").andExpect(status().isBadRequest());
		list("page", "-1").andExpect(status().isBadRequest());
	}

	@Test
	void onlyAdminsMayUseTheEndpoints() throws Exception {
		for (String role : List.of("STUDENT", "STAFF")) {
			String auth = "Bearer " + TestJwt.token(secret, role, String.valueOf(alice));
			mvc.perform(get("/admin/users").header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isForbidden());
			patchUser(auth, alice, "{\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
		}
		mvc.perform(get("/admin/users")).andExpect(status().isUnauthorized());
		assertThat(role(alice)).isEqualTo("STUDENT");
	}

	@Test
	void updatesNameAndRoleAndAuditsIt() throws Exception {
		patchUser(adminAuth, alice, "{\"firstName\":\" Alicia \",\"lastName\":\"Wonder\",\"role\":\"STAFF\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.firstName").value("Alicia"))
			.andExpect(jsonPath("$.lastName").value("Wonder"))
			.andExpect(jsonPath("$.role").value("STAFF"))
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		assertThat(jdbc.queryForMap("SELECT first_name, last_name, role FROM \"user\" WHERE id = ?", alice))
			.containsEntry("first_name", "Alicia").containsEntry("role", "STAFF");
		Map<String, Object> entry = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'USER_UPDATED'");
		assertThat(entry).containsEntry("actor_user_id", admin).containsEntry("target_entity", "USER")
			.containsEntry("target_id", alice).containsEntry("outcome", "SUCCESS");
		assertThat(entry.get("details").toString()).contains("STUDENT", "STAFF").doesNotContain("Alicia")
			.doesNotContain("Wonder");
	}

	@Test
	void anUnchangedPatchWritesNoAudit() throws Exception {
		patchUser(adminAuth, alice, "{\"role\":\"STUDENT\",\"status\":\"ACTIVE\"}").andExpect(status().isOk());
		patchUser(adminAuth, alice, "{}").andExpect(status().isOk());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isZero();
	}

	@Test
	void deactivatingRevokesAllRefreshTokensAndStopsLogin() throws Exception {
		mvc.perform(post("/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"identifier\":\"bob\",\"password\":\"bobs-password-1\"}"))
			.andExpect(status().isOk());
		assertThat(activeRefreshTokens(bob)).isEqualTo(1);
		long other = activeRefreshTokens(alice);
		jdbc.update("INSERT INTO refresh_token (user_id, token_hash, expires_at) VALUES (?, 'h1', NOW() + INTERVAL '1 day')", alice);

		patchUser(adminAuth, bob, "{\"status\":\"DEACTIVATED\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DEACTIVATED"));

		assertThat(statusOf(bob)).isEqualTo("DISABLED");
		assertThat(activeRefreshTokens(bob)).isZero();
		assertThat(activeRefreshTokens(alice)).isEqualTo(other + 1);  // other users keep their sessions
		mvc.perform(post("/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"identifier\":\"bob\",\"password\":\"bobs-password-1\"}"))
			.andExpect(status().isUnauthorized());
		Map<String, Object> entry = jdbc.queryForMap("SELECT * FROM audit_log WHERE action = 'USER_DEACTIVATED'");
		assertThat(entry).containsEntry("actor_user_id", admin).containsEntry("target_id", bob);
	}

	@Test
	void anAccountCanBeActivatedAgain() throws Exception {
		patchUser(adminAuth, carol, "{\"status\":\"ACTIVE\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));
		assertThat(statusOf(carol)).isEqualTo("ACTIVE");
		assertThat(jdbc.queryForObject("SELECT details::text FROM audit_log WHERE action = 'USER_UPDATED'",
				String.class)).contains("ACTIVE");
	}

	@Test
	void anAdminCannotDeactivateOrDemoteThemselves() throws Exception {
		jdbc.update("UPDATE \"user\" SET role = 'ADMIN' WHERE id = ?", alice);  // a second admin exists

		patchUser(adminAuth, admin, "{\"status\":\"DEACTIVATED\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SELF_CHANGE_FORBIDDEN"));
		patchUser(adminAuth, admin, "{\"role\":\"STAFF\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SELF_CHANGE_FORBIDDEN"));

		assertThat(role(admin)).isEqualTo("ADMIN");
		assertThat(statusOf(admin)).isEqualTo("ACTIVE");
		// harmless changes of their own account are fine
		patchUser(adminAuth, admin, "{\"firstName\":\"Adele\",\"role\":\"ADMIN\"}").andExpect(status().isOk());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'USER_DEACTIVATED'",
				Integer.class)).isZero();
	}

	@Test
	void deactivatedAdminCannotUseTheirStillValidToken() throws Exception {
		// admin2 is deactivated, but their access token is still valid for a while: the account is checked on every
		// request, so the token no longer carries admin rights and the last active admin cannot be removed with it
		long admin2 = data.user("admin2", "ADMIN");
		data.userStatus(admin2, "DISABLED");
		String staleAuth = "Bearer " + TestJwt.token(secret, "ADMIN", String.valueOf(admin2));

		patchUser(staleAuth, admin, "{\"status\":\"DEACTIVATED\"}").andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		patchUser(staleAuth, admin, "{\"role\":\"STUDENT\"}").andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		assertThat(role(admin)).isEqualTo("ADMIN");
		assertThat(statusOf(admin)).isEqualTo("ACTIVE");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isZero();
	}

	@Test
	void anotherAdminCanBeDemotedOrDeactivatedWhileOneRemains() throws Exception {
		long admin2 = data.user("admin2", "ADMIN");

		patchUser(adminAuth, admin2, "{\"role\":\"STAFF\"}").andExpect(status().isOk());
		jdbc.update("UPDATE \"user\" SET role = 'ADMIN' WHERE id = ?", admin2);
		patchUser(adminAuth, admin2, "{\"status\":\"DEACTIVATED\"}").andExpect(status().isOk());
		assertThat(statusOf(admin2)).isEqualTo("DISABLED");
	}

	@Test
	void invalidChangesAreRejectedAndNothingIsChanged() throws Exception {
		patchUser(adminAuth, alice, "{\"firstName\":\"  \"}").andExpect(status().isBadRequest());
		patchUser(adminAuth, alice, "{\"lastName\":\"" + "x".repeat(51) + "\"}").andExpect(status().isBadRequest());
		patchUser(adminAuth, alice, "{\"status\":\"INVITED\"}").andExpect(status().isBadRequest());
		patchUser(adminAuth, alice, "{\"status\":\"DISABLED\"}").andExpect(status().isBadRequest());
		patchUser(adminAuth, alice, "{\"role\":\"WIZARD\"}").andExpect(status().isBadRequest());
		patchUser(adminAuth, 999999, "{\"firstName\":\"X\"}").andExpect(status().isNotFound());
		assertThat(jdbc.queryForObject("SELECT first_name FROM \"user\" WHERE id = ?", String.class, alice))
			.isEqualTo("Alice");
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class)).isZero();
	}

	// ---- helpers ----

	private ResultActions list(String... queryPairs) throws Exception {
		var request = get("/admin/users").header(HttpHeaders.AUTHORIZATION, adminAuth);
		for (int i = 0; i < queryPairs.length; i += 2) {
			request.queryParam(queryPairs[i], queryPairs[i + 1]);
		}
		return mvc.perform(request);
	}

	private ResultActions patchUser(String auth, long id, String body) throws Exception {
		return mvc.perform(patch("/admin/users/" + id).header(HttpHeaders.AUTHORIZATION, auth)
			.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private String role(long id) {
		return jdbc.queryForObject("SELECT role FROM \"user\" WHERE id = ?", String.class, id);
	}

	private String statusOf(long id) {
		return jdbc.queryForObject("SELECT status FROM \"user\" WHERE id = ?", String.class, id);
	}

	private long activeRefreshTokens(long userId) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE user_id = ? AND revoked_at IS NULL",
				Long.class, userId);
	}

}
