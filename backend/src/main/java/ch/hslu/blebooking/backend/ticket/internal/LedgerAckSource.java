package ch.hslu.blebooking.backend.ticket.internal;

import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.ticket.TerminalAckSource;

/**
 * {@code ack} of a terminal update from the stored receipts (docs/api/ble-protocol.md §13.1 step 5).
 */
@Component
class LedgerAckSource implements TerminalAckSource {

	private final ReceiptLedger ledger;

	LedgerAckSource(ReceiptLedger ledger) {
		this.ledger = ledger;
	}

	@Override
	public long ackFor(long terminalId) {
		return ledger.contiguousEventNumber(terminalId);
	}

}
