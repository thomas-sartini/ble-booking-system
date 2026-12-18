package ch.hslu.blebooking.backend.common.security;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.common.TestEndpoints;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.TestJwt;

/**
 * Checks the security baseline: access token required, /auth/** open, roles from the token.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, TestEndpoints.class })
class SecurityIT {

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private JdbcTemplate jdbc;

	@Value("${app.jwt.secret}")
	private String secret;

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
	}

	@Test
	void requestWithoutTokenIsRejected() throws Exception {
		mvc.perform(get("/test/authenticated"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void authEndpointsDoNotNeedToken() throws Exception {
		// no endpoint exists yet, so 404 instead of 401 shows that security let the request through
		mvc.perform(get("/auth/does-not-exist"))
			.andExpect(status().isNotFound());
	}

	@Test
	void actuatorHealthDoesNotNeedToken() throws Exception {
		mvc.perform(get("/actuator/health"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("UP"));
	}

	@Test
	void otherActuatorEndpointsAreNotExposed() throws Exception {
		// Other actuator endpoints are not exposed, even with a valid token
		mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.token(secret, "STUDENT", new TestData(jdbc).roleUserId("STUDENT")))))
			.andExpect(status().isNotFound());
	}

	@Test
	void validTokenIsAccepted() throws Exception {
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.token(secret, "STUDENT", new TestData(jdbc).roleUserId("STUDENT")))))
			.andExpect(status().isOk());
	}

	@Test
	void expiredTokenIsRejected() throws Exception {
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.expiredToken(secret, "STUDENT"))))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void tokenWithWrongSignatureIsRejected() throws Exception {
		String forged = TestJwt.token("another-secret-that-is-also-32-bytes-long", "ADMIN");
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, bearer(forged)))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void wrongRoleIsForbidden() throws Exception {
		mvc.perform(get("/test/admin").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.token(secret, "STUDENT", new TestData(jdbc).roleUserId("STUDENT")))))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
	}

	@Test
	void adminRoleIsAccepted() throws Exception {
		mvc.perform(get("/test/admin").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.token(secret, "ADMIN", new TestData(jdbc).roleUserId("ADMIN")))))
			.andExpect(status().isOk());
	}

	@Test
	void deactivatedAdminLosesAdminRightsWhileItsTokenIsStillValid() throws Exception {
		long admin = new TestData(jdbc).user("deactivated-admin-" + System.nanoTime(), "ADMIN");
		String token = bearer(TestJwt.token(secret, "ADMIN", Long.toString(admin)));
		jdbc.update("UPDATE \"user\" SET status = 'DISABLED' WHERE id = ?", admin);

		mvc.perform(get("/test/admin").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isForbidden());
	}

	@Test
	void deactivatedAccountHasNoAccessAtAllWhileItsTokenIsStillValid() throws Exception {
		long student = new TestData(jdbc).user("deactivated-student-" + System.nanoTime(), "STUDENT");
		String token = bearer(TestJwt.token(secret, "STUDENT", Long.toString(student)));
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk());

		jdbc.update("UPDATE \"user\" SET status = 'DISABLED' WHERE id = ?", student);

		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isForbidden())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("FORBIDDEN"))
			.andExpect(jsonPath("$.detail").value("Your account is not active."));
	}

	@Test
	void demotedAdminLosesAdminRightsWhileItsTokenIsStillValid() throws Exception {
		long admin = new TestData(jdbc).user("demoted-admin-" + System.nanoTime(), "ADMIN");
		String token = bearer(TestJwt.token(secret, "ADMIN", Long.toString(admin)));
		jdbc.update("UPDATE \"user\" SET role = 'STUDENT' WHERE id = ?", admin);

		mvc.perform(get("/test/admin").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isForbidden());
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, token))
			.andExpect(status().isOk());
	}

	@Test
	void tokenOfUnknownAccountHasNoAccess() throws Exception {
		mvc.perform(get("/test/authenticated").header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.token(secret, "ADMIN", "999999999"))))
			.andExpect(status().isForbidden());
	}

	private static String bearer(String token) {
		return "Bearer " + token;
	}

}
