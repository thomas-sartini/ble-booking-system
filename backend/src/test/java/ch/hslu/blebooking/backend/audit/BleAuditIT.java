package ch.hslu.blebooking.backend.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.device.DeviceService;
import ch.hslu.blebooking.backend.device.RegisterDeviceRequest;
import ch.hslu.blebooking.backend.device.RegisteredDevice;
import ch.hslu.blebooking.backend.resource.ProvisioningBundle;
import ch.hslu.blebooking.backend.resource.RegisterTerminalRequest;
import ch.hslu.blebooking.backend.resource.TerminalAdministration;
import ch.hslu.blebooking.backend.resource.UpdateTerminalStatusRequest;
import ch.hslu.blebooking.backend.ticket.IssueTicketRequest;
import ch.hslu.blebooking.backend.ticket.TicketIssuing;
import ch.hslu.blebooking.backend.ticket.TicketResponse;

/**
 * The BLE audit actions of docs/api/ble-protocol.md §13.5 that are written outside the receipt upload: one entry per
 * action, with the documented details and never a ticket, key or signature. RECEIPT_ACCEPTED and RECEIPT_REJECTED
 * are covered by ReceiptUploadIT.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
class BleAuditIT {

	private static final Instant NOW = Instant.parse("2027-03-01T09:00:00Z");
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private DeviceService devices;

	@Autowired
	private TerminalAdministration terminals;

	@Autowired
	private TicketIssuing tickets;

	@Autowired
	private ReceiptLedger ledger;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcTemplate jdbc;

	private TestData data;
	private long user;
	private long admin;
	private long locker;

	@BeforeEach
	void setUp() {
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(NOW);
		user = data.user("anna", "STUDENT");
		admin = data.user("admin", "ADMIN");
		locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
	}

	@Test
	void deviceRegisteredAndRevoked() {
		String publicKey = BleTestKeys.randomPublicKeyB64u();
		RegisteredDevice device = devices.register(user, new RegisterDeviceRequest("Phone", publicKey));
		// registering the same key again is no new registration
		devices.register(user, new RegisterDeviceRequest("Phone", publicKey));

		Map<String, Object> registered = single("DEVICE_REGISTERED");
		assertEntry(registered, user, "DEVICE", device.device().id(), "SUCCESS");
		assertThat(detailsMap(registered))
			.isEqualTo(Map.of("deviceId", device.device().id(), "keyId", device.device().keyId()));
		assertThat((String) registered.get("details")).doesNotContain(publicKey);

		devices.revoke(device.device().id(), user);
		devices.revoke(device.device().id(), user); // idempotent, no second entry

		Map<String, Object> revoked = single("DEVICE_REVOKED");
		assertEntry(revoked, user, "DEVICE", device.device().id(), "SUCCESS");
		assertThat(details(revoked).propertyNames()).containsExactlyInAnyOrder("deviceId", "keyId");
	}

	@Test
	void aFourthDeviceRevokesTheOldestAndBothAreAudited() {
		long oldest = devices.register(user, new RegisterDeviceRequest("1", BleTestKeys.randomPublicKeyB64u()))
			.device().id();
		devices.register(user, new RegisterDeviceRequest("2", BleTestKeys.randomPublicKeyB64u()));
		devices.register(user, new RegisterDeviceRequest("3", BleTestKeys.randomPublicKeyB64u()));
		devices.register(user, new RegisterDeviceRequest("4", BleTestKeys.randomPublicKeyB64u()));

		assertThat(entries("DEVICE_REGISTERED")).hasSize(4);
		assertThat(single("DEVICE_REVOKED").get("target_id")).isEqualTo(oldest);
	}

	@Test
	void terminalRegisteredAndStatusChanged() {
		String publicKey = BleTestKeys.randomPublicKeyB64u();
		ProvisioningBundle bundle = terminals.register(admin, new RegisterTerminalRequest(locker, publicKey));
		long tid = bundle.terminalId();

		Map<String, Object> registered = single("TERMINAL_REGISTERED");
		assertEntry(registered, admin, "TERMINAL", tid, "SUCCESS");
		assertThat(detailsMap(registered)).isEqualTo(Map.of("tid", tid, "resourceId", locker, "status", "ACTIVE"));
		assertThat((String) registered.get("details")).doesNotContain(publicKey);

		terminals.updateStatus(admin, tid, new UpdateTerminalStatusRequest("INACTIVE"));
		terminals.updateStatus(admin, tid, new UpdateTerminalStatusRequest("INACTIVE")); // no change, no entry
		assertThatThrownBy(() -> terminals.updateStatus(admin, tid, new UpdateTerminalStatusRequest("BROKEN")))
			.isInstanceOf(ApiException.class);

		Map<String, Object> changed = single("TERMINAL_STATUS_CHANGED");
		assertEntry(changed, admin, "TERMINAL", tid, "SUCCESS");
		assertThat(details(changed).get("status").stringValue()).isEqualTo("INACTIVE");
	}

	@Test
	void ticketIssuedAndDenied() {
		long device = devices.register(user, new RegisterDeviceRequest("Phone", BleTestKeys.randomPublicKeyB64u()))
			.device().id();
		terminals.register(admin, new RegisterTerminalRequest(locker, BleTestKeys.randomPublicKeyB64u()));
		long booking = data.booking(user, locker, NOW.plus(Duration.ofMinutes(5)), NOW.plus(Duration.ofHours(1)),
				"BOOKED");

		TicketResponse ticket = tickets.issue(booking, user, new IssueTicketRequest(device));

		Map<String, Object> issued = single("TICKET_ISSUED");
		assertEntry(issued, user, "BOOKING", booking, "SUCCESS");
		JsonNode details = details(issued);
		assertThat(details.propertyNames()).containsExactlyInAnyOrder("bookingId", "deviceId", "jti", "exp");
		assertThat(details.get("bookingId").longValue()).isEqualTo(booking);
		assertThat(details.get("deviceId").longValue()).isEqualTo(device);
		assertThat(details.get("exp").longValue()).isEqualTo(ticket.expiresAt().getEpochSecond());
		assertThat(UUID.fromString(details.get("jti").stringValue())).isNotNull();
		String raw = (String) issued.get("details");
		assertThat(raw).doesNotContain(ticket.ticket()).doesNotContain(ticket.ticket().split("\\.")[2])
			.doesNotContain(ticket.terminalUpdate().split("\\.")[2]);

		// denied: someone else's booking → NOT_FOUND (also audited, e.g. probing)
		long other = data.user("other", "STUDENT");
		assertThatThrownBy(() -> tickets.issue(booking, other, new IssueTicketRequest(device)))
			.isInstanceOf(ApiException.class);
		Map<String, Object> denied = single("TICKET_DENIED");
		assertEntry(denied, other, "BOOKING", booking, "FAILURE");
		assertThat(detailsMap(denied)).isEqualTo(Map.of("bookingId", booking, "code", "NOT_FOUND"));
		assertThat(single("TICKET_ISSUED")).isEqualTo(issued);
	}

	@Test
	void anActorThatIsNoUserIsStoredAsNull() {
		long unknownUser = admin + 1000;
		assertThatThrownBy(() -> tickets.issue(1, unknownUser, new IssueTicketRequest(1L)))
			.isInstanceOf(ApiException.class);

		Map<String, Object> denied = single("TICKET_DENIED");
		assertThat(denied.get("actor_user_id")).isNull();
		assertThat(detailsMap(denied)).isEqualTo(Map.of("bookingId", 1L, "code", "FORBIDDEN"));
	}

	@Test
	void receiptConflictOncePerReason() {
		String key = "AAAAAAAAAAAAAAAAAAAAAA";
		data.device(user, BleTestKeys.randomPublicKeyB64u(), key, false);
		long tid = data.terminal(locker, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		long booking = data.booking(user, locker, NOW, NOW.plus(Duration.ofHours(1)), "BOOKED");
		long courier = data.user("courier", "STUDENT");

		// AUTO_END before its CHECK_IN: OUT_OF_ORDER now, AUTO_END once the CHECK_IN arrives; the CHECK_IN itself is
		// clean, so three receipts in, two conflicts out
		ledger.record(receipt(tid, 1, ReceiptType.AUTO_END, booking, key), courier);
		ledger.record(receipt(tid, 2, ReceiptType.CHECK_IN, booking, key), user);
		ledger.record(receipt(tid, 2, ReceiptType.CHECK_IN, booking, key), courier); // duplicate: nothing

		List<Map<String, Object>> conflicts = entries("RECEIPT_CONFLICT");
		assertThat(conflicts).hasSize(2);
		assertEntry(conflicts.get(0), courier, "TERMINAL", tid, "WARNING");
		assertThat(detailsMap(conflicts.get(0)))
			.isEqualTo(Map.of("tid", tid, "en", 1L, "reason", "OUT_OF_ORDER"));
		// caused by the CHECK_IN upload
		assertEntry(conflicts.get(1), user, "TERMINAL", tid, "WARNING");
		assertThat(details(conflicts.get(1)).get("reason").stringValue()).isEqualTo("AUTO_END");
		assertThat(conflicts).allSatisfy(c -> assertThat((String) c.get("details")).doesNotContain("A".repeat(86)));
	}

	private TerminalReceipt receipt(long tid, long en, ReceiptType type, long booking, String dkid) {
		UUID op = type == ReceiptType.AUTO_END ? null : new UUID(0, en);
		UUID jti = type == ReceiptType.CHECK_IN ? new UUID(1, en) : null;
		return new TerminalReceipt(tid, en, type, op, jti, booking, dkid, NOW.plusSeconds(en), TimeQuality.TRUSTED,
				"A".repeat(86), "{}");
	}

	private Map<String, Object> single(String action) {
		List<Map<String, Object>> entries = entries(action);
		assertThat(entries).as(action).hasSize(1);
		return entries.getFirst();
	}

	private List<Map<String, Object>> entries(String action) {
		return jdbc.queryForList("""
				SELECT actor_user_id, target_entity, target_id, outcome, details::text AS details
				FROM audit_log WHERE action = ? ORDER BY id""", action);
	}

	private static void assertEntry(Map<String, Object> entry, long actor, String targetEntity, long targetId,
			String outcome) {
		assertThat(entry.get("actor_user_id")).as("actor").isEqualTo(actor);
		assertThat(entry.get("target_entity")).as("target_entity").isEqualTo(targetEntity);
		assertThat(entry.get("target_id")).as("target_id").isEqualTo(targetId);
		assertThat(entry.get("outcome")).as("outcome").isEqualTo(outcome);
	}

	private static JsonNode details(Map<String, Object> entry) {
		return JSON.readTree((String) entry.get("details"));
	}

	/** Details as a map; JSON numbers as long, so they compare with ids. */
	private static Map<String, Object> detailsMap(Map<String, Object> entry) {
		Map<String, Object> details = new java.util.LinkedHashMap<>();
		details(entry).properties().forEach(p -> details.put(p.getKey(),
				p.getValue().isNumber() ? (Object) p.getValue().longValue() : p.getValue().stringValue()));
		return details;
	}

}
