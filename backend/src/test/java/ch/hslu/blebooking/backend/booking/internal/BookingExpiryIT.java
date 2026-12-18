package ch.hslu.blebooking.backend.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.ReceiptConflictReason;
import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Recorded;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.MutableClock;
import ch.hslu.blebooking.backend.common.TestData;
import ch.hslu.blebooking.backend.common.crypto.BleTestKeys;

/**
 * Booking expiry job (docs/api/ble-protocol.md §13.3, §13.4, D-S7): both transitions at the exact edge, a second run,
 * races with a receipt on the same booking and late receipts after the job. The scheduler is off in tests
 * ({@code app.booking.expiry.enabled=false}); the tests run the job directly.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import({ TestcontainersConfiguration.class, MutableClock.Config.class })
@RecordApplicationEvents
class BookingExpiryIT {

	private static final Instant START = Instant.parse("2027-03-01T09:00:00Z");
	private static final Instant END = START.plus(Duration.ofHours(1));
	private static final Instant MISSING_CHECKOUT_EDGE = END.plus(Duration.ofHours(24));
	private static final Instant ACTUAL_START = START.plus(Duration.ofMinutes(3));
	private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);
	private static final String OWNER_KEY = "AAAAAAAAAAAAAAAAAAAAAA";

	@Autowired
	private BookingExpiryJob job;

	@Autowired
	private ReceiptLedger ledger;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactions;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private ApplicationEvents events;

	private final ExecutorService pool = Executors.newSingleThreadExecutor();
	private TestData data;
	private long owner;
	private long locker;
	private long terminal;
	private long nextEventNumber;

	@BeforeEach
	void setUp() {
		data = new TestData(jdbc);
		data.deleteAll();
		clock.set(START);
		owner = data.user("owner", "STUDENT");
		data.device(owner, BleTestKeys.randomPublicKeyB64u(), OWNER_KEY, false);
		locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		terminal = data.terminal(locker, BleTestKeys.randomPublicKeyB64u(), "ACTIVE");
		nextEventNumber = 1;
	}

	@AfterEach
	void stopPool() {
		pool.shutdownNow();
	}

	@Test
	void schedulerIsOffInTests() {
		assertThat(context.getBeansOfType(BookingExpiryScheduling.class)).isEmpty();
	}

	// --- BOOKED → NO_SHOW ---

	@Test
	void bookedBecomesNoShowRightAfterItsEnd() {
		long booking = booking("BOOKED");

		clock.set(END);
		assertThat(job.run()).isZero();
		assertThat(data.bookingStatus(booking)).isEqualTo("BOOKED");

		clock.set(END.plus(ONE_MICRO));
		assertThat(job.run()).isEqualTo(1);

		assertBooking(booking, "NO_SHOW", null, null, null);
		assertThat(finished()).containsExactly(new BookingFinished(booking, BookingStatus.NO_SHOW, null, null, null));
		assertThat(expiryAudit()).containsExactly(
				"BOOKING_NO_SHOW|null|" + booking + "|{\"ownerId\": " + owner + ", \"bookingId\": " + booking + "}");
	}

	// --- CHECKED_IN → COMPLETED (MISSING_CHECKOUT) ---

	@Test
	void checkedInIsCompletedRightAfterEndPlus24Hours() {
		long booking = checkedInBooking();

		clock.set(MISSING_CHECKOUT_EDGE);
		assertThat(job.run()).isZero();
		assertThat(data.bookingStatus(booking)).isEqualTo("CHECKED_IN");

		clock.set(MISSING_CHECKOUT_EDGE.plus(ONE_MICRO));
		assertThat(job.run()).isEqualTo(1);

		assertBooking(booking, "COMPLETED", ACTUAL_START, END, "MISSING_CHECKOUT");
		assertThat(finished()).containsExactly(new BookingFinished(booking, BookingStatus.COMPLETED, ACTUAL_START, END,
				BookingEndReason.MISSING_CHECKOUT));
		assertThat(expiryAudit()).containsExactly("BOOKING_MISSING_CHECKOUT|null|" + booking + "|{\"ownerId\": "
				+ owner + ", \"bookingId\": " + booking + "}");
	}

	/** Audit entries of the expiry job (FR-07.03): action|actor|target|details, written by the system. */
	private java.util.List<String> expiryAudit() {
		return jdbc.queryForList("""
				SELECT action || '|' || COALESCE(actor_user_id::text, 'null') || '|' || target_id || '|' || details::text
				FROM audit_log WHERE action IN ('BOOKING_NO_SHOW', 'BOOKING_MISSING_CHECKOUT') ORDER BY id""",
				String.class);
	}

	@Test
	void otherBookingsAreLeftAlone() {
		long future = data.booking(owner, locker, START.plus(Duration.ofDays(3)), END.plus(Duration.ofDays(3)),
				"BOOKED");
		long cancelled = booking("CANCELLED");
		long noShow = booking("NO_SHOW");
		long completed = data.booking(owner, locker, START.minus(Duration.ofDays(1)), END.minus(Duration.ofDays(1)),
				"COMPLETED");
		long checkedInRecently = data.booking(owner, locker, START.plus(Duration.ofHours(2)),
				END.plus(Duration.ofHours(2)), "CHECKED_IN");
		jdbc.update("UPDATE booking SET actual_start = ? WHERE id = ?", utc(ACTUAL_START), checkedInRecently);

		clock.set(MISSING_CHECKOUT_EDGE.plus(Duration.ofHours(1)));
		assertThat(job.run()).isZero();

		assertThat(data.bookingStatus(future)).isEqualTo("BOOKED");
		assertThat(data.bookingStatus(cancelled)).isEqualTo("CANCELLED");
		assertThat(data.bookingStatus(noShow)).isEqualTo("NO_SHOW");
		assertThat(data.bookingStatus(completed)).isEqualTo("COMPLETED");
		assertThat(data.bookingStatus(checkedInRecently)).isEqualTo("CHECKED_IN");
		assertThat(finished()).isEmpty();
		assertThat(expiryAudit()).isEmpty();
	}

	// --- exactly once ---

	@Test
	void aSecondRunChangesNothing() {
		long missing = checkedInBooking();
		long noShow = data.booking(owner, locker, START.plus(Duration.ofHours(2)), END.plus(Duration.ofHours(2)),
				"BOOKED");
		clock.set(MISSING_CHECKOUT_EDGE.plusSeconds(1));
		assertThat(job.run()).isEqualTo(2);
		Map<String, Object> noShowRow = bookingRow(noShow);
		Map<String, Object> missingRow = bookingRow(missing);

		clock.set(MISSING_CHECKOUT_EDGE.plus(Duration.ofDays(7)));
		assertThat(job.run()).isZero();

		assertThat(bookingRow(noShow)).isEqualTo(noShowRow);
		assertThat(bookingRow(missing)).isEqualTo(missingRow);
		assertThat(finished()).hasSize(2);
	}

	@Test
	void theEndOfOneBookingIsCommittedOnItsOwn() {
		long first = booking("BOOKED");
		long second = data.booking(owner, locker, START.plus(Duration.ofHours(2)), END.plus(Duration.ofHours(2)),
				"BOOKED");
		clock.set(END.plusSeconds(1));

		// only the first one is overdue at this time; a later run (e.g. after a restart) ends the second
		assertThat(job.run()).isEqualTo(1);
		clock.set(END.plus(Duration.ofHours(2)).plusSeconds(1));
		assertThat(job.run()).isEqualTo(1);

		assertThat(data.bookingStatus(first)).isEqualTo("NO_SHOW");
		assertThat(data.bookingStatus(second)).isEqualTo("NO_SHOW");
		assertThat(finished()).extracting(BookingFinished::bookingId).containsExactly(first, second);
	}

	// --- races with a receipt on the same booking ---

	@Test
	void aReceiptThatHoldsTheBookingFirstWins() throws Exception {
		long booking = booking("BOOKED");
		clock.set(END.plusSeconds(1));

		// another transaction holds the row (like ReceiptStore) and checks the booking in once the job waits for it
		CountDownLatch locked = new CountDownLatch(1);
		Future<?> receipt = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
			jdbc.queryForObject("SELECT id FROM booking WHERE id = ? FOR UPDATE", Long.class, booking);
			locked.countDown();
			awaitLockWaiter();
			jdbc.update("UPDATE booking SET status = 'CHECKED_IN', actual_start = ? WHERE id = ?", utc(ACTUAL_START),
					booking);
		}));
		locked.await(10, TimeUnit.SECONDS);

		assertThat(job.run()).isZero();
		receipt.get(10, TimeUnit.SECONDS);

		assertBooking(booking, "CHECKED_IN", ACTUAL_START, null, null);
		assertThat(finished()).isEmpty();
	}

	@Test
	void aReceiptThatWaitsForTheJobSeesNoShowAndIsALateSync() throws Exception {
		long booking = booking("BOOKED");
		clock.set(END.plusSeconds(1));

		// another transaction holds the row (like the job) and sets NO_SHOW once the receipt waits for it
		CountDownLatch locked = new CountDownLatch(1);
		Future<?> jobLike = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
			jdbc.queryForObject("SELECT id FROM booking WHERE id = ? FOR UPDATE", Long.class, booking);
			locked.countDown();
			awaitLockWaiter();
			jdbc.update("UPDATE booking SET status = 'NO_SHOW' WHERE id = ?", booking);
		}));
		locked.await(10, TimeUnit.SECONDS);

		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_IN), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));
		jobLike.get(10, TimeUnit.SECONDS);

		assertBooking(booking, "CHECKED_IN", ACTUAL_START, null, null);
	}

	// --- late receipts after the job ---

	@Test
	void lateCheckInAfterNoShowIsALateSync() {
		long booking = booking("BOOKED");
		clock.set(END.plusSeconds(1));
		job.run();

		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_IN), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));
		assertBooking(booking, "CHECKED_IN", ACTUAL_START, null, null);

		// the loan is real: its end completes the booking, which reports the corrected outcome (§13.4)
		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_OUT), owner)).isEqualTo(Recorded.stored(null));
		assertThat(finished()).extracting(BookingFinished::status)
			.containsExactly(BookingStatus.NO_SHOW, BookingStatus.COMPLETED);
		// and the job does not touch it again
		assertThat(job.run()).isZero();
	}

	@Test
	void lateCheckOutAfterMissingCheckoutIsALateCheckout() {
		long booking = checkedInBooking();
		clock.set(MISSING_CHECKOUT_EDGE.plusSeconds(1));
		job.run();

		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_OUT), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_CHECKOUT));
		assertThat(ledger.record(receipt(booking, ReceiptType.AUTO_END), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_CHECKOUT));

		assertBooking(booking, "COMPLETED", ACTUAL_START, END, "MISSING_CHECKOUT");
		assertThat(finished()).hasSize(1);
	}

	@Test
	void anEndReceiptWaitingForItsCheckInIsAppliedAfterNoShow() {
		long booking = booking("BOOKED");
		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_OUT), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.OUT_OF_ORDER));
		clock.set(END.plusSeconds(1));
		job.run();

		assertThat(ledger.record(receipt(booking, ReceiptType.CHECK_IN), owner))
			.isEqualTo(Recorded.stored(ReceiptConflictReason.LATE_SYNC));

		assertBooking(booking, "COMPLETED", ACTUAL_START, END.minusSeconds(60), "CHECK_OUT");
	}

	// --- helpers ---

	/** Blocks until another session waits for a row lock (the job or a receipt in the test thread). */
	private void awaitLockWaiter() {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			Integer waiting = jdbc.queryForObject(
					"SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()",
					Integer.class);
			if (waiting != null && waiting > 0) {
				return;
			}
			Thread.onSpinWait();
		}
		throw new IllegalStateException("nobody waited for the booking row");
	}

	private long booking(String status) {
		return data.booking(owner, locker, START, END, status);
	}

	private long checkedInBooking() {
		long booking = booking("CHECKED_IN");
		jdbc.update("UPDATE booking SET actual_start = ? WHERE id = ?", utc(ACTUAL_START), booking);
		return booking;
	}

	private TerminalReceipt receipt(long booking, ReceiptType type) {
		UUID op = type == ReceiptType.AUTO_END ? null : UUID.randomUUID();
		UUID jti = type == ReceiptType.CHECK_IN ? UUID.randomUUID() : null;
		Instant ts = type == ReceiptType.CHECK_IN ? ACTUAL_START : END.minusSeconds(60);
		return new TerminalReceipt(terminal, nextEventNumber++, type, op, jti, booking, OWNER_KEY, ts,
				TimeQuality.TRUSTED, "A".repeat(86), "{}");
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

	private java.util.List<BookingFinished> finished() {
		return events.stream(BookingFinished.class).toList();
	}

	private static Instant instant(Object value) {
		return value == null ? null : ((Timestamp) value).toInstant();
	}

	private static java.time.OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
