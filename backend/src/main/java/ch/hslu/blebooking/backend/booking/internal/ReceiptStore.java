package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.booking.ReceiptLedger.Outcome;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Recorded;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;

/**
 * One attempt to store a receipt, in its own transaction. {@link ReceiptLedgerService} retries once when a concurrent
 * upload of the same event wins the unique constraint (terminal_id, event_number).
 */
@Service
class ReceiptStore {

	private final ReceiptRepository receipts;
	private final BookingRepository bookings;
	private final ReceiptApplication application;
	private final Clock clock;

	ReceiptStore(ReceiptRepository receipts, BookingRepository bookings, ReceiptApplication application, Clock clock) {
		this.receipts = receipts;
		this.bookings = bookings;
		this.application = application;
		this.clock = clock;
	}

	/**
	 * Stores and applies a new receipt (§13.1 steps 3–4). The booking row is locked before the receipt is stored, so
	 * receipts of one booking are applied one after the other; a DUPLICATE or CONFLICT touches nothing.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Recorded store(TerminalReceipt receipt, long uploaderId) {
		Optional<Receipt> stored = receipts.findByTerminalIdAndEventNumber(receipt.terminalId(),
				receipt.eventNumber());
		if (stored.isPresent()) {
			return Recorded.of(stored.get().hasSameContentAs(receipt) ? Outcome.DUPLICATE : Outcome.CONFLICT);
		}
		Optional<Booking> booking = bookings.lockById(receipt.bookingId());
		if (booking.isEmpty()) {
			return Recorded.of(Outcome.UNKNOWN_BOOKING);
		}
		Receipt saved = receipts.saveAndFlush(Receipt.of(receipt, clock.instant().truncatedTo(ChronoUnit.MICROS)));
		application.applyNew(booking.get(), saved, uploaderId);
		return Recorded.stored(saved.getConflictReason());
	}

	@Transactional(readOnly = true)
	public long contiguousEventNumber(long terminalId) {
		return receipts.contiguousEventNumber(terminalId);
	}

}
