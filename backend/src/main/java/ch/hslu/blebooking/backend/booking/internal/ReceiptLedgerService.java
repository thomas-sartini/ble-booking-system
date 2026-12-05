package ch.hslu.blebooking.backend.booking.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Recorded;

/**
 * Stores receipts and applies them to their bookings (docs/api/ble-protocol.md §13.1 steps 3–5, §13.2).
 * <p>
 * Not transactional itself: each attempt runs in its own transaction in {@link ReceiptStore}. When two couriers
 * upload the same event at once, both see no stored event and both insert; the unique constraint rolls one back, and
 * the retry finds the other one's row and answers DUPLICATE or CONFLICT.
 */
@Service
class ReceiptLedgerService implements ReceiptLedger {

	private static final Logger log = LoggerFactory.getLogger(ReceiptLedgerService.class);

	private final ReceiptStore store;

	ReceiptLedgerService(ReceiptStore store) {
		this.store = store;
	}

	@Override
	public Recorded record(TerminalReceipt receipt, long uploaderId) {
		try {
			return store.store(receipt, uploaderId);
		}
		catch (DataIntegrityViolationException e) {
			log.debug("Receipt tid {} en {} stored concurrently, comparing with the stored one",
					receipt.terminalId(), receipt.eventNumber());
			return store.store(receipt, uploaderId);
		}
	}

	@Override
	public long contiguousEventNumber(long terminalId) {
		return store.contiguousEventNumber(terminalId);
	}

}
