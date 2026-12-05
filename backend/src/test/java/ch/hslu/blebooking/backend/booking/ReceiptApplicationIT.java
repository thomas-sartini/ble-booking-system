package ch.hslu.blebooking.backend.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Outcome;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Recorded;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;

/**
 * Receipts applied to bookings (docs/api/ble-protocol.md §13.1 step 4, §13.2, §13.4): every row of the transition and
 * conflict table, out-of-order delivery in both orders, repeated events, wrong devices and BookingFinished.
 * Through the public {@link ReceiptLedger}; format and signatures are covered by the upload tests. No @Transactional,
 * so real commits are tested.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
class ReceiptApplicationIT {

	private static final Instant START = Instant.parse("2027-03-01T09:00:00Z");
	private static final Instant END = START.plus(Duration.ofHours(1));
	private static final Instant CHECK_IN_TS = START.plus(Duration.ofMinutes(2));
	private static final Instant CHECK_OUT_TS = START.plus(Duration.ofMinutes(50));
	/** dkid of the owner's device. */
	private static final String OWNER_KEY = "AAAAAAAAAAAAAAAAAAAAAA";
	/** dkid of the owner's revoked device. */
	private static final String REVOKED_KEY = "BBBBBBBBBBBBBBBBBBBBBA";
	/** dkid of another user's device. */
	private static final String OTHER_KEY = "CCCCCCCCCCCCCCCCCCCCCA";
	/** dkid of no device. */
	private static final String UNKNOWN_KEY = "DDDDDDDDDDDDDDDDDDDDDA";

	@Autowired
	private ReceiptLedger ledger;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private ApplicationEvents events;

	private TestData data;
	private long owner;
	private long locker;
	private long terminal;
	private long nextEventNumber;

	@BeforeEach
	void setUp() {
		data = new TestData(jdbc);
		data.deleteAll();
		owner = data.user("owner", "STUDENT");
		long other = data.user("other", "STUDENT");
		data.device(owner, BleTestKeys.randomPublicKeyB64u(), OWNER_KEY, false);
		data.device(owner, BleTestKeys.randomPublicKeyB64u(), REVOKED_KEY, true);
		data.device(other, BleTestKeys.randomPublicKeyB64u(), OTHER_KEY, false);
		locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		terminal = data.terminal(locker, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		nextEventNumber = 1;
	}

	// --- CHECK_IN (§13.2 rows 1-4) ---

	@Test
	void checkInOnBookedStartsTheBooking() {
		long booking = booking("BOOKED");

		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(null));

		assertBooking(booking, "CHECKED_IN", CHECK_IN_TS, null, null);
		assertThat(conflicts()).containsExactly((String) null);
		assertThat(finished()).isEmpty();
	}

	@Test
	void checkInOnNoShowStartsTheBookingWithLateSync() {
		long booking = booking("NO_SHOW");

		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));

		assertBooking(booking, "CHECKED_IN", CHECK_IN_TS, null, null);
	}

	@Test
	void checkInOnCancelledChangesNothing() {
		long booking = booking("CANCELLED");

		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.BOOKING_CANCELLED));

		assertBooking(booking, "CANCELLED", null, null, null);
	}

	@Test
	void checkInOnStartedBookingsChangesNothing() {
		long checkedIn = booking("CHECKED_IN");
		jdbc.update("UPDATE booking SET actual_start = ? WHERE id = ?", utc(START), checkedIn);
		long completed = completedBooking("CHECK_OUT");

		assertThat(record(checkIn(checkedIn))).isEqualTo(Recorded.stored(ReceiptConflictReason.ALREADY_STARTED));
		assertThat(record(checkIn(completed))).isEqualTo(Recorded.stored(ReceiptConflictReason.ALREADY_STARTED));

		assertBooking(checkedIn, "CHECKED_IN", START, null, null);
		assertBooking(completed, "COMPLETED", START, END, "CHECK_OUT");
		assertThat(finished()).isEmpty();
	}

	// --- CHECK_OUT / AUTO_END on CHECKED_IN (rows 5-6) ---

	@Test
	void checkOutCompletesTheBookingAndPublishesBookingFinished() {
		long booking = booking("BOOKED");
		record(checkIn(booking));

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(null));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(finished()).containsExactly(new BookingFinished(booking, BookingStatus.COMPLETED, CHECK_IN_TS,
				CHECK_OUT_TS, BookingEndReason.CHECK_OUT));
	}

	@Test
	void autoEndCompletesTheBookingAndIsAlwaysAConflict() {
		long booking = booking("BOOKED");
		record(checkIn(booking));

		assertThat(record(autoEnd(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.AUTO_END));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "AUTO_END");
		assertThat(finished()).containsExactly(new BookingFinished(booking, BookingStatus.COMPLETED, CHECK_IN_TS,
				CHECK_OUT_TS, BookingEndReason.AUTO_END));
	}

	// --- out of order (row 7) ---

	@Test
	void checkOutBeforeCheckInIsAppliedWhenTheCheckInArrives() {
		long booking = booking("BOOKED");

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.OUT_OF_ORDER));
		assertBooking(booking, "BOOKED", null, null, null);
		assertThat(finished()).isEmpty();

		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(null));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(conflicts()).containsOnlyNulls().hasSize(2);
		assertThat(finished()).hasSize(1);
	}

	@Test
	void bothDeliveryOrdersEndTheSame() {
		long inOrder = booking("BOOKED");
		long reversed = data.booking(owner, locker, START.plus(Duration.ofDays(1)), END.plus(Duration.ofDays(1)),
				"BOOKED");

		record(checkIn(inOrder));
		record(checkOut(inOrder));
		record(checkOut(reversed));
		record(checkIn(reversed));

		assertBooking(inOrder, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertBooking(reversed, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(conflicts()).containsOnlyNulls().hasSize(4);
		assertThat(finished()).extracting(BookingFinished::bookingId).containsExactly(inOrder, reversed);
	}

	@Test
	void autoEndBeforeCheckInKeepsItsAutoEndConflict() {
		long booking = booking("BOOKED");

		assertThat(record(autoEnd(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.OUT_OF_ORDER));
		record(checkIn(booking));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "AUTO_END");
		assertThat(conflicts()).containsExactly("AUTO_END", null);
	}

	@Test
	void endBeforeCheckInOnANoShowBooking() {
		long booking = booking("NO_SHOW");

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.OUT_OF_ORDER));
		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(conflicts()).containsExactly(null, "LATE_SYNC");
		assertThat(finished()).hasSize(1);
	}

	@Test
	void aResolvedOutOfOrderConflictIsStillAppliedAndReopenedIfItChanges() {
		long booking = booking("BOOKED");
		record(autoEnd(booking));
		jdbc.update("UPDATE receipt SET conflict_resolved_at = NOW()");

		record(checkIn(booking));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "AUTO_END");
		Map<String, Object> autoEnd = jdbc.queryForMap(
				"SELECT conflict_reason, conflict_resolved_at FROM receipt WHERE type = 'AUTO_END'");
		assertThat(autoEnd.get("conflict_reason")).isEqualTo("AUTO_END");
		assertThat(autoEnd.get("conflict_resolved_at")).isNull();
	}

	@Test
	void twoWaitingEndReceiptsCompleteTheBookingOnce() {
		long booking = booking("BOOKED");
		record(checkOut(booking));
		record(autoEnd(booking));

		record(checkIn(booking));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(conflicts()).containsExactly(null, "ALREADY_ENDED", null);
		assertThat(finished()).hasSize(1);
	}

	// --- after MISSING_CHECKOUT, a second end, cancelled (row 8 and the cases the table has no row for) ---

	@Test
	void endAfterMissingCheckoutIsALateCheckout() {
		long booking = completedBooking("MISSING_CHECKOUT");

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_CHECKOUT));
		assertThat(record(autoEnd(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_CHECKOUT));

		assertBooking(booking, "COMPLETED", START, END, "MISSING_CHECKOUT");
		assertThat(finished()).isEmpty();
	}

	@Test
	void secondEndReceiptChangesNothing() {
		long booking = booking("BOOKED");
		record(checkIn(booking));
		record(checkOut(booking));

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.ALREADY_ENDED));
		assertThat(record(autoEnd(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.ALREADY_ENDED));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(finished()).hasSize(1);
	}

	@Test
	void endOnCancelledChangesNothing() {
		long booking = booking("CANCELLED");

		assertThat(record(checkOut(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.BOOKING_CANCELLED));
		assertThat(record(checkIn(booking))).isEqualTo(Recorded.stored(ReceiptConflictReason.BOOKING_CANCELLED));

		assertBooking(booking, "CANCELLED", null, null, null);
		assertThat(conflicts()).containsExactly("BOOKING_CANCELLED", "BOOKING_CANCELLED");
	}

	// --- WRONG_DEVICE (row 9) ---

	@Test
	void receiptsOfAnotherUsersOrAnUnknownDeviceChangeNothing() {
		long booking = booking("BOOKED");

		assertThat(record(receipt(booking, ReceiptType.CHECK_IN, OTHER_KEY, TimeQuality.TRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.WRONG_DEVICE));
		assertThat(record(receipt(booking, ReceiptType.CHECK_IN, UNKNOWN_KEY, TimeQuality.TRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.WRONG_DEVICE));
		assertBooking(booking, "BOOKED", null, null, null);

		record(checkIn(booking));
		assertThat(record(receipt(booking, ReceiptType.CHECK_OUT, OTHER_KEY, TimeQuality.UNTRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.WRONG_DEVICE));
		assertBooking(booking, "CHECKED_IN", CHECK_IN_TS, null, null);
		assertThat(finished()).isEmpty();
	}

	@Test
	void wrongDeviceEndReceiptIsNotAppliedLaterEither() {
		long booking = booking("BOOKED");
		record(receipt(booking, ReceiptType.CHECK_OUT, OTHER_KEY, TimeQuality.TRUSTED));

		record(checkIn(booking));

		assertBooking(booking, "CHECKED_IN", CHECK_IN_TS, null, null);
		assertThat(conflicts()).containsExactly("WRONG_DEVICE", null);
	}

	@Test
	void aRevokedDeviceOfTheOwnerIsTheOwners() {
		long booking = booking("BOOKED");
		record(checkIn(booking));

		// D-S6: a blocked device can still end its loan
		assertThat(record(receipt(booking, ReceiptType.CHECK_OUT, REVOKED_KEY, TimeQuality.TRUSTED)))
			.isEqualTo(Recorded.stored(null));
		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
	}

	// --- UNTRUSTED_TIME (row 10) ---

	@Test
	void untrustedTimeIsAppliedWithAConflict() {
		long booking = booking("BOOKED");

		assertThat(record(receipt(booking, ReceiptType.CHECK_IN, OWNER_KEY, TimeQuality.UNTRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.UNTRUSTED_TIME));
		assertThat(record(receipt(booking, ReceiptType.CHECK_OUT, OWNER_KEY, TimeQuality.UNTRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.UNTRUSTED_TIME));

		assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
		assertThat(finished()).hasSize(1);
	}

	@Test
	void aStateConflictWinsOverUntrustedTime() {
		long booking = booking("NO_SHOW");

		// time quality stays in its own column
		assertThat(record(receipt(booking, ReceiptType.CHECK_IN, OWNER_KEY, TimeQuality.UNTRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));
		assertThat(record(receipt(booking, ReceiptType.AUTO_END, OWNER_KEY, TimeQuality.UNTRUSTED)))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.AUTO_END));
		assertThat(jdbc.queryForList("SELECT time_quality FROM receipt", String.class)).containsOnly("U");
	}

	// --- repeated events, idempotency ---

	@Test
	void aDuplicateUploadChangesNothing() {
		long booking = booking("BOOKED");
		TerminalReceipt checkIn = checkIn(booking);
		TerminalReceipt checkOut = checkOut(booking);
		record(checkOut);
		record(checkIn);
		List<Map<String, Object>> before = receiptRows();
		Map<String, Object> bookingBefore = bookingRow(booking);

		assertThat(record(checkIn)).isEqualTo(Recorded.of(Outcome.DUPLICATE));
		assertThat(record(checkOut)).isEqualTo(Recorded.of(Outcome.DUPLICATE));

		assertThat(receiptRows()).isEqualTo(before);
		assertThat(bookingRow(booking)).isEqualTo(bookingBefore);
		assertThat(finished()).hasSize(1);
	}

	@Test
	void aRepeatedCheckInWithANewEventNumberIsAlreadyStarted() {
		long booking = booking("BOOKED");
		record(checkIn(booking));

		assertThat(record(receipt(booking, ReceiptType.CHECK_IN, OWNER_KEY, TimeQuality.TRUSTED,
				CHECK_IN_TS.plusSeconds(60)))).isEqualTo(Recorded.stored(ReceiptConflictReason.ALREADY_STARTED));

		assertBooking(booking, "CHECKED_IN", CHECK_IN_TS, null, null);
	}

	@Test
	void concurrentCheckInAndCheckOutAlwaysCompleteTheBooking() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			for (int day = 1; day <= 10; day++) {
				long booking = data.booking(owner, locker, START.plus(Duration.ofDays(day)),
						END.plus(Duration.ofDays(day)), "BOOKED");
				TerminalReceipt checkIn = checkIn(booking);
				TerminalReceipt checkOut = checkOut(booking);
				CountDownLatch start = new CountDownLatch(1);
				List<Future<Recorded>> results = new ArrayList<>();
				for (TerminalReceipt receipt : List.of(checkOut, checkIn)) {
					results.add(pool.submit(() -> {
						start.await();
						return ledger.record(receipt, owner);
					}));
				}
				start.countDown();
				for (Future<Recorded> result : results) {
					assertThat(result.get().outcome()).isEqualTo(Outcome.STORED);
				}
				assertBooking(booking, "COMPLETED", CHECK_IN_TS, CHECK_OUT_TS, "CHECK_OUT");
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(jdbc.queryForList("SELECT conflict_reason FROM receipt", String.class)).containsOnlyNulls();
	}

	// --- helpers ---

	private Recorded record(TerminalReceipt receipt) {
		return ledger.record(receipt, owner);
	}

	private long booking(String status) {
		return data.booking(owner, locker, START, END, status);
	}

	/** COMPLETED with actual times START..END and the given end reason. */
	private long completedBooking(String endReason) {
		long booking = booking("COMPLETED");
		jdbc.update("UPDATE booking SET actual_start = ?, actual_end = ?, end_reason = ? WHERE id = ?", utc(START),
				utc(END), endReason, booking);
		return booking;
	}

	private TerminalReceipt checkIn(long booking) {
		return receipt(booking, ReceiptType.CHECK_IN, OWNER_KEY, TimeQuality.TRUSTED);
	}

	private TerminalReceipt checkOut(long booking) {
		return receipt(booking, ReceiptType.CHECK_OUT, OWNER_KEY, TimeQuality.TRUSTED);
	}

	private TerminalReceipt autoEnd(long booking) {
		return receipt(booking, ReceiptType.AUTO_END, OWNER_KEY, TimeQuality.TRUSTED);
	}

	private TerminalReceipt receipt(long booking, ReceiptType type, String dkid, TimeQuality quality) {
		return receipt(booking, type, dkid, quality, type == ReceiptType.CHECK_IN ? CHECK_IN_TS : CHECK_OUT_TS);
	}

	private TerminalReceipt receipt(long booking, ReceiptType type, String dkid, TimeQuality quality, Instant ts) {
		UUID op = type == ReceiptType.AUTO_END ? null : UUID.randomUUID();
		UUID jti = type == ReceiptType.CHECK_IN ? UUID.randomUUID() : null;
		return new TerminalReceipt(terminal, nextEventNumber++, type, op, jti, booking, dkid, ts, quality,
				"A".repeat(86), "{}");
	}

	private void assertBooking(long booking, String status, Instant actualStart, Instant actualEnd,
			String endReason) {
		Map<String, Object> row = bookingRow(booking);
		assertThat(row.get("status")).as("status").isEqualTo(status);
		assertThat(instant(row.get("actual_start"))).as("actual_start").isEqualTo(actualStart);
		assertThat(instant(row.get("actual_end"))).as("actual_end").isEqualTo(actualEnd);
		assertThat(row.get("end_reason")).as("end_reason").isEqualTo(endReason);
	}

	private Map<String, Object> bookingRow(long booking) {
		return jdbc.queryForMap("SELECT status, actual_start, actual_end, end_reason FROM booking WHERE id = ?",
				booking);
	}

	/** conflict_reason of every receipt, in event number order. */
	private List<String> conflicts() {
		return jdbc.queryForList("SELECT conflict_reason FROM receipt ORDER BY event_number", String.class);
	}

	private List<Map<String, Object>> receiptRows() {
		return jdbc.queryForList("SELECT * FROM receipt ORDER BY event_number");
	}

	private List<BookingFinished> finished() {
		return events.stream(BookingFinished.class).toList();
	}

	private static Instant instant(Object value) {
		return value == null ? null : ((Timestamp) value).toInstant();
	}

	private static java.time.OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
