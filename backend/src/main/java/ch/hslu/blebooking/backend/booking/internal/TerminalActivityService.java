package ch.hslu.blebooking.backend.booking.internal;

import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.resource.TerminalActivity;

/** Last event and last receipt time per terminal, from the stored receipts. */
@Service
class TerminalActivityService implements TerminalActivity {

	private final ReceiptRepository receipts;

	TerminalActivityService(ReceiptRepository receipts) {
		this.receipts = receipts;
	}

	@Override
	@Transactional(readOnly = true)
	public List<Activity> forTerminals(Collection<Long> terminalIds) {
		return terminalIds.isEmpty() ? List.of() : receipts.activityOf(terminalIds);
	}

}
