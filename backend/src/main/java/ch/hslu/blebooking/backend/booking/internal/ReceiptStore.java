package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.booking.ReceiptLedger.Outcome;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;

/**
 * One attempt to store a receipt, in its own transaction. {@link ReceiptLedgerService} retries once when a concurrent
 * upload of the same event wins the unique constraint (terminal_id, event_number).
 */
@Service
class ReceiptStore {

	private final ReceiptRepository receipts;
	private final BookingRepository bookings;
	private final Clock clock;

	ReceiptStore(ReceiptRepository receipts, BookingRepository bookings, Clock clock) {
		this.receipts = receipts;
		this.bookings = bookings;
		this.clock = clock;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Outcome store(TerminalReceipt receipt) {
		Optional<Receipt> stored = receipts.findByTerminalIdAndEventNumber(receipt.terminalId(),
				receipt.eventNumber());
		if (stored.isPresent()) {
			return stored.get().hasSameContentAs(receipt) ? Outcome.DUPLICATE : Outcome.CONFLICT;
		}
		if (!bookings.existsById(receipt.bookingId())) {
			return Outcome.UNKNOWN_BOOKING;
		}
		receipts.saveAndFlush(Receipt.of(receipt, clock.instant().truncatedTo(ChronoUnit.MICROS)));
		return Outcome.STORED;
	}

	@Transactional(readOnly = true)
	public long contiguousEventNumber(long terminalId) {
		return receipts.contiguousEventNumber(terminalId);
	}

}
