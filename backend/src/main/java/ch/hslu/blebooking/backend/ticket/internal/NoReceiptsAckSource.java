package ch.hslu.blebooking.backend.ticket.internal;

import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.ticket.TerminalAckSource;

/**
 * Placeholder until receipts are stored (#179): the backend has stored no event of any terminal yet, so
 * {@code ack = 0}. An ack of 0 never makes a terminal delete unacknowledged receipts (§10.6: {@code ack = max(ack,
 * update.ack)}).
 */
@Component
class NoReceiptsAckSource implements TerminalAckSource {

	@Override
	public long ackFor(long terminalId) {
		return 0;
	}

}
