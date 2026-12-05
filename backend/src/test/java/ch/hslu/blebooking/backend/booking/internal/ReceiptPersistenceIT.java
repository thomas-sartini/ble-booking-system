package ch.hslu.blebooking.backend.booking.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import ch.hslu.blebooking.backend.TestcontainersConfiguration;
import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.TestData;

/**
 * Receipt and booking lifecycle columns through JPA (docs/api/ble-protocol.md §9.6, §13.6). Every repository call
 * runs in its own transaction, so values are read back from the database, not from the persistence context.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ReceiptPersistenceIT {

	private static final Instant START = Instant.parse("2026-11-02T08:00:00Z");
	private static final Instant END = Instant.parse("2026-11-02T09:00:00Z");
	private static final String SIGNATURE = "A".repeat(86);
	private static final String DKID = "AAECAwQFBgcICQoLDA0ODw";

	@Autowired
	private ReceiptRepository receipts;

	@Autowired
	private BookingRepository bookings;

	@Autowired
	private JdbcTemplate jdbc;

	private TestData data;
	private long booking;
	private long terminal;
	private long otherTerminal;

	@BeforeEach
	void setUp() {
		data = new TestData(jdbc);
		data.deleteAll();
		long user = data.user("anna", "STUDENT");
		long locker = data.resource("Locker", null, "MOBILE", "1.00", "ACTIVE", "A");
		long room = data.resource("Room", null, "FIXED", "0.00", "ACTIVE", "B");
		terminal = data.terminal(locker, "k1", "ACTIVE");
		otherTerminal = data.terminal(room, "k2", "ACTIVE");
		booking = data.booking(user, locker, START, END, "BOOKED");
	}

	@Test
	void receiptRoundTrip() {
		UUID op = UUID.randomUUID();
		UUID jti = UUID.randomUUID();
		String raw = """
				{"v":1,"tid":%d,"rid":1,"en":42,"op":"%s","act":"CHECK_IN","bid":%d,"dkid":"%s","jti":"%s",\
				"ts":1793606400,"tq":"T","sig":"%s"}""".formatted(terminal, op, booking, DKID, jti, SIGNATURE);
		Instant receivedAt = Instant.parse("2026-11-02T08:05:00Z");

		UUID id = receipts.save(new Receipt(booking, terminal, 42, ReceiptType.CHECK_IN, op, jti, DKID, START,
				TimeQuality.TRUSTED, SIGNATURE, raw, receivedAt)).getId();

		Receipt loaded = receipts.findById(id).orElseThrow();
		assertThat(loaded.getBookingId()).isEqualTo(booking);
		assertThat(loaded.getTerminalId()).isEqualTo(terminal);
		assertThat(loaded.getEventNumber()).isEqualTo(42);
		assertThat(loaded.getType()).isEqualTo(ReceiptType.CHECK_IN);
		assertThat(loaded.getOperationId()).isEqualTo(op);
		assertThat(loaded.getTicketJti()).isEqualTo(jti);
		assertThat(loaded.getDeviceKeyId()).isEqualTo(DKID);
		assertThat(loaded.getReceiptTime()).isEqualTo(START);
		assertThat(loaded.getTimeQuality()).isEqualTo(TimeQuality.TRUSTED);
		assertThat(loaded.getSignature()).isEqualTo(SIGNATURE);
		assertThat(loaded.getReceivedAt()).isEqualTo(receivedAt);
		assertThat(loaded.getConflictReason()).isNull();
		assertThat(loaded.getConflictResolvedAt()).isNull();

		// raw is stored as JSON, not as a JSON string, so it can be queried field by field
		assertThat(jdbc.queryForObject("SELECT raw ->> 'act' FROM receipt WHERE id = ?", String.class, id))
			.isEqualTo("CHECK_IN");
		assertThat(jdbc.queryForObject("SELECT time_quality FROM receipt WHERE id = ?", String.class, id))
			.isEqualTo("T");
		assertThat(loaded.getRaw()).contains("\"en\"").contains("42");

		assertThat(receipts.findByTerminalIdAndEventNumber(terminal, 42)).map(Receipt::getId).contains(id);
		assertThat(receipts.findByTerminalIdAndEventNumber(otherTerminal, 42)).isEmpty();
	}

	@Test
	void autoEndWithoutOperationAndTicketRoundTrips() {
		UUID id = receipts.save(receipt(terminal, 7, ReceiptType.AUTO_END, TimeQuality.UNTRUSTED)).getId();

		Receipt loaded = receipts.findById(id).orElseThrow();
		assertThat(loaded.getType()).isEqualTo(ReceiptType.AUTO_END);
		assertThat(loaded.getOperationId()).isNull();
		assertThat(loaded.getTicketJti()).isNull();
		assertThat(loaded.getTimeQuality()).isEqualTo(TimeQuality.UNTRUSTED);
	}

	@Test
	void secondReceiptWithSameTerminalAndEventNumberIsRejected() {
		receipts.save(receipt(terminal, 5, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		receipts.save(receipt(otherTerminal, 5, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));

		assertThatThrownBy(() -> receipts.save(receipt(terminal, 5, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED)))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(receipts.count()).isEqualTo(2);
	}

	@Test
	void contiguousEventNumberStopsAtTheFirstGap() {
		assertThat(receipts.contiguousEventNumber(terminal)).isZero();

		receipts.save(receipt(terminal, 2, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		assertThat(receipts.contiguousEventNumber(terminal)).isZero();

		receipts.save(receipt(terminal, 1, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		receipts.save(receipt(terminal, 4, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		assertThat(receipts.contiguousEventNumber(terminal)).isEqualTo(2);

		receipts.save(receipt(terminal, 3, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		assertThat(receipts.contiguousEventNumber(terminal)).isEqualTo(4);
		// per terminal
		assertThat(receipts.contiguousEventNumber(otherTerminal)).isZero();
	}

	@Test
	void receiptsOfABookingInTerminalOrder() {
		receipts.save(receipt(terminal, 9, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));
		receipts.save(receipt(terminal, 3, ReceiptType.CHECK_OUT, TimeQuality.TRUSTED));

		assertThat(receipts.findByBookingIdOrderByEventNumber(booking)).extracting(Receipt::getEventNumber)
			.containsExactly(3L, 9L);
	}

	@Test
	void bookingLifecycleColumnsRoundTrip() {
		Booking fresh = bookings.findById(booking).orElseThrow();
		assertThat(fresh.getActualStart()).isNull();
		assertThat(fresh.getActualEnd()).isNull();
		assertThat(fresh.getEndReason()).isNull();

		Instant actualStart = START.plus(3, ChronoUnit.MINUTES);
		Instant actualEnd = END.minus(5, ChronoUnit.MINUTES);
		jdbc.update("""
				UPDATE booking SET status = 'COMPLETED', actual_start = ?, actual_end = ?, end_reason = 'AUTO_END'
				WHERE id = ?""", utc(actualStart), utc(actualEnd), booking);

		Booking completed = bookings.findById(booking).orElseThrow();
		assertThat(completed.getStatus()).isEqualTo(BookingStatus.COMPLETED);
		assertThat(completed.getActualStart()).isEqualTo(actualStart);
		assertThat(completed.getActualEnd()).isEqualTo(actualEnd);
		assertThat(completed.getEndReason()).isEqualTo(BookingEndReason.AUTO_END);

		jdbc.update("UPDATE booking SET status = 'NO_SHOW', actual_start = NULL, actual_end = NULL, end_reason = NULL"
				+ " WHERE id = ?", booking);
		assertThat(bookings.findById(booking).orElseThrow().getStatus()).isEqualTo(BookingStatus.NO_SHOW);
	}

	private Receipt receipt(long terminalId, long eventNumber, ReceiptType type, TimeQuality quality) {
		UUID op = type == ReceiptType.AUTO_END ? null : UUID.randomUUID();
		UUID jti = type == ReceiptType.CHECK_IN ? UUID.randomUUID() : null;
		return new Receipt(booking, terminalId, eventNumber, type, op, jti, DKID, START, quality, SIGNATURE, "{}",
				Instant.now().truncatedTo(ChronoUnit.MICROS));
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
