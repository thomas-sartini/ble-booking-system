package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.ReceiptConflictAdministration;
import ch.hslu.blebooking.backend.booking.ReceiptConflictDto;
import ch.hslu.blebooking.backend.booking.ResolveReceiptConflictRequest;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;

/**
 * Lists and resolves receipt conflicts (docs/api/ble-protocol.md §12.4). The receipt row is locked while it is
 * resolved, so a concurrent receipt application that changes the reason (§13.2) runs before or after, never in
 * between.
 */
@Service
class ReceiptConflictService implements ReceiptConflictAdministration {

	private static final String OPEN = "OPEN";

	private final ReceiptRepository receipts;
	private final AuditTrail audit;
	private final Clock clock;

	ReceiptConflictService(ReceiptRepository receipts, AuditTrail audit, Clock clock) {
		this.receipts = receipts;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public List<ReceiptConflictDto> list(String status) {
		if (!OPEN.equals(status)) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be OPEN.");
		}
		return receipts.findOpenConflicts().stream().map(ReceiptConflictService::toDto).toList();
	}

	@Override
	@Transactional
	public ReceiptConflictDto resolve(long adminUserId, String receiptId, ResolveReceiptConflictRequest request) {
		String note = request == null || request.note() == null ? "" : request.note().strip();
		if (note.isEmpty()) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "note is required.");
		}
		if (note.length() > MAX_NOTE_LENGTH) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"note must be at most " + MAX_NOTE_LENGTH + " characters.");
		}
		Receipt receipt = parse(receiptId).flatMap(receipts::lockById)
			.filter(r -> r.getConflictReason() != null)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Receipt conflict not found."));
		if (receipt.resolveConflict(clock.instant().truncatedTo(ChronoUnit.MICROS))) {
			// target_id is a number; the receipt id is a UUID and goes into the details (§13.5)
			audit.record(new AuditEntry(adminUserId, "RECEIPT_CONFLICT_RESOLVED", "RECEIPT", null,
					AuditOutcome.SUCCESS, Map.of("receiptId", receipt.getId().toString(), "note", note)));
		}
		return toDto(receipt);
	}

	private static Optional<UUID> parse(String id) {
		try {
			return Optional.of(UUID.fromString(id));
		}
		catch (IllegalArgumentException | NullPointerException e) {
			return Optional.empty();
		}
	}

	private static ReceiptConflictDto toDto(Receipt r) {
		return new ReceiptConflictDto(r.getId(), r.getTerminalId(), r.getEventNumber(), r.getType(), r.getBookingId(),
				r.getConflictReason(), r.getReceivedAt(), r.getConflictResolvedAt());
	}

}
