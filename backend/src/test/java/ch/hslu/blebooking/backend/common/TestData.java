package ch.hslu.blebooking.backend.common;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserts test fixtures with plain SQL, so entities need no test-only setters.
 */
public final class TestData {

	private final JdbcTemplate jdbc;

	public TestData(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Deletes all rows, children before parents. */
	public void deleteAll() {
		for (String table : new String[] { "audit_log", "event_publication", "receipt", "invoice", "booking", "terminal", "availability", "resource",
				"refresh_token", "one_time_token", "invitation", "device", "\"user\"" }) {
			jdbc.update("DELETE FROM " + table);
		}
	}

	/**
	 * Id (as the token subject) of an ACTIVE user with the role, created on first use. For tests that only need a valid
	 * token of a role: the backend checks on every request that the account exists and is ACTIVE, and takes the role
	 * from the database.
	 */
	public String roleUserId(String role) {
		String username = "token-" + role.toLowerCase();
		var ids = jdbc.queryForList("SELECT id FROM \"user\" WHERE username = ?", Long.class, username);
		return Long.toString(ids.isEmpty() ? user(username, role) : ids.getFirst());
	}

	public long user(String username, String role) {
		return user(username, role, null);
	}

	/** ACTIVE user that can log in with the password behind the given hash. */
	public long user(String username, String role, String passwordHash) {
		return jdbc.queryForObject("""
				INSERT INTO "user" (email, username, password_hash, role, status, first_name, last_name,
				                    failed_attempts)
				VALUES (?, ?, ?, ?, 'ACTIVE', 'Test', 'User', 0) RETURNING id
				""", Long.class, username + "@test.com", username, passwordHash, role);
	}

	public void userFirstName(long userId, String firstName) {
		jdbc.update("UPDATE \"user\" SET first_name = ? WHERE id = ?", firstName, userId);
	}

	public void userStatus(long userId, String status) {
		jdbc.update("UPDATE \"user\" SET status = ? WHERE id = ?", status, userId);
	}

	public void resourceStatus(long resourceId, String status) {
		jdbc.update("UPDATE resource SET status = ? WHERE id = ?", status, resourceId);
	}

	public int bookingCount() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM booking", Integer.class);
	}

	public void deleteBookings() {
		jdbc.update("DELETE FROM event_publication");
		jdbc.update("DELETE FROM booking");
	}

	public String bookingStatus(long bookingId) {
		return jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String.class, bookingId);
	}

	public long resource(String name, String description, String type, String price, String status,
			String position) {
		return jdbc.queryForObject("""
				INSERT INTO resource (name, description, price_per_hour, status, type, position)
				VALUES (?, ?, ?, ?, ?, ?) RETURNING id
				""", Long.class, name, description, new BigDecimal(price), status, type, position);
	}

	public void window(long resourceId, int dayOfWeek, String start, String end, String role) {
		jdbc.update("""
				INSERT INTO availability (resource_id, day_of_week, start_time, end_time, permitted_role)
				VALUES (?, ?, ?, ?, ?)
				""", resourceId, dayOfWeek, LocalTime.parse(start), LocalTime.parse(end), role);
	}

	public long booking(long userId, long resourceId, Instant start, Instant end, String status) {
		return jdbc.queryForObject("""
				INSERT INTO booking (user_id, resource_id, start_time, end_time, status, locked_price)
				VALUES (?, ?, ?, ?, ?, 0) RETURNING id
				""", Long.class, userId, resourceId, utc(start), utc(end), status);
	}

	/** Device of a user with a valid P-256 key; {@code revoked} sets revoked_at. */
	public long device(long userId, String publicKeyB64u, String keyId, boolean revoked) {
		return jdbc.queryForObject("""
				INSERT INTO device (user_id, name, public_key, key_id, revoked_at)
				VALUES (?, 'Test phone', ?, ?, CASE WHEN ? THEN NOW() END) RETURNING id
				""", Long.class, userId, publicKeyB64u, keyId, revoked);
	}

	/** Terminal of a resource; status ACTIVE, INACTIVE or REMOVED. */
	public long terminal(long resourceId, String publicKeyB64u, String status) {
		return jdbc.queryForObject("""
				INSERT INTO terminal (resource_id, public_key, status) VALUES (?, ?, ?) RETURNING id
				""", Long.class, resourceId, publicKeyB64u, status);
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
