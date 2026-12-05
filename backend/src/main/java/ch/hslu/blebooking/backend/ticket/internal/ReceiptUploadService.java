package ch.hslu.blebooking.backend.ticket.internal;

import java.security.interfaces.ECPublicKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.ReceiptLedger;
import ch.hslu.blebooking.backend.booking.ReceiptLedger.Recorded;
import ch.hslu.blebooking.backend.common.crypto.CryptoFormatException;
import ch.hslu.blebooking.backend.common.crypto.EcdsaSignatures;
import ch.hslu.blebooking.backend.common.crypto.P256;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.RegisteredTerminal;
import ch.hslu.blebooking.backend.resource.TerminalDirectory;
import ch.hslu.blebooking.backend.resource.TerminalStatus;
import ch.hslu.blebooking.backend.ticket.ReceiptRejectReason;
import ch.hslu.blebooking.backend.ticket.ReceiptStatus;
import ch.hslu.blebooking.backend.ticket.ReceiptUpload;
import ch.hslu.blebooking.backend.ticket.ReceiptUploadRequest;
import ch.hslu.blebooking.backend.ticket.ReceiptUploadResponse;
import ch.hslu.blebooking.backend.ticket.ReceiptUploadResponse.Result;
import ch.hslu.blebooking.backend.ticket.TerminalAckSource;
import ch.hslu.blebooking.backend.ticket.TerminalUpdateSigningService;
import ch.hslu.blebooking.backend.ticket.internal.ReceiptFormat.InvalidReceiptException;
import ch.hslu.blebooking.backend.ticket.internal.ReceiptFormat.ParsedReceipt;

/**
 * Receipt upload (docs/api/ble-protocol.md §12.3, §13.1). Every receipt is checked and stored on its own: one bad
 * receipt never affects the others, and each stored receipt is committed in its own transaction by the booking
 * module. The acks are read after all receipts are processed, so the order of the receipts in the request does not
 * matter.
 * <p>
 * Checks per receipt, in the order of §13.1: terminal known and not REMOVED, format, signature, {@code rid} = the
 * terminal's resource, then stored / duplicate / conflict. INACTIVE terminals still deliver receipts: they were
 * taken out of service, but the events they recorded before are real.
 */
@Service
class ReceiptUploadService implements ReceiptUpload {

	static final int MAX_RECEIPTS = 20;

	private static final Logger log = LoggerFactory.getLogger(ReceiptUploadService.class);

	private final UploadRateLimiter rateLimiter;
	private final TerminalDirectory terminals;
	private final ReceiptLedger ledger;
	private final TerminalAckSource acks;
	private final TerminalUpdateSigningService updateSigner;
	private final AuditTrail audit;

	ReceiptUploadService(UploadRateLimiter rateLimiter, TerminalDirectory terminals, ReceiptLedger ledger,
			TerminalAckSource acks, TerminalUpdateSigningService updateSigner, AuditTrail audit) {
		this.rateLimiter = rateLimiter;
		this.terminals = terminals;
		this.ledger = ledger;
		this.acks = acks;
		this.updateSigner = updateSigner;
		this.audit = audit;
	}

	@Override
	public ReceiptUploadResponse upload(long userId, ReceiptUploadRequest request) {
		if (!rateLimiter.tryAcquire(userId)) {
			throw new ApiException(ErrorCode.TOO_MANY_REQUESTS,
					"Too many receipt uploads. Try again in a minute.");
		}
		List<JsonNode> receipts = request == null ? null : request.receipts();
		if (receipts == null || receipts.isEmpty() || receipts.size() > MAX_RECEIPTS) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"receipts must contain 1 to " + MAX_RECEIPTS + " receipts.");
		}

		List<Result> results = new ArrayList<>(receipts.size());
		Set<Long> acknowledgedTerminals = new LinkedHashSet<>();
		for (JsonNode receipt : receipts) {
			Result result = process(userId, receipt);
			results.add(result);
			if (result.status() != ReceiptStatus.REJECTED) {
				acknowledgedTerminals.add(result.tid());
			}
		}

		List<String> updates = acknowledgedTerminals.stream()
			.map(tid -> updateSigner.sign(tid, acks.ackFor(tid)).jws())
			.toList();
		return new ReceiptUploadResponse(results, updates);
	}

	private Result process(long userId, JsonNode receipt) {
		Long tid = ReceiptFormat.positiveOrNull(receipt, "tid");
		Long en = ReceiptFormat.positiveOrNull(receipt, "en");
		if (tid == null) {
			return reject(userId, tid, en, ReceiptRejectReason.INVALID_RECEIPT, "tid missing or invalid");
		}

		// 1. terminal exists and is not REMOVED
		Optional<RegisteredTerminal> found = terminals.findById(tid);
		if (found.isEmpty()) {
			return reject(userId, tid, en, ReceiptRejectReason.UNKNOWN_TERMINAL, "unknown terminal");
		}
		RegisteredTerminal terminal = found.get();
		if (terminal.status() == TerminalStatus.REMOVED) {
			return reject(userId, tid, en, ReceiptRejectReason.TERMINAL_REMOVED, "terminal removed");
		}

		// 2. format, signature, rid
		ParsedReceipt parsed;
		try {
			parsed = ReceiptFormat.parse(receipt);
		}
		catch (InvalidReceiptException e) {
			return reject(userId, tid, en, ReceiptRejectReason.INVALID_RECEIPT, e.getMessage());
		}
		if (!signedByTerminal(parsed, terminal)) {
			return reject(userId, tid, en, ReceiptRejectReason.INVALID_SIGNATURE, "signature invalid");
		}
		if (parsed.rid() != terminal.resourceId()) {
			return reject(userId, tid, en, ReceiptRejectReason.INVALID_RECEIPT,
					"rid " + parsed.rid() + " is not the terminal's resource");
		}

		// 3. store unless (tid, en) exists, then apply to the booking
		// 4. a booking conflict never rejects the receipt (§13.2): ACCEPTED, audited as WARNING (§13.5)
		Recorded recorded = ledger.record(parsed.toTerminalReceipt());
		return switch (recorded.outcome()) {
			case STORED -> {
				audit.record(new AuditEntry(userId, "RECEIPT_ACCEPTED", "TERMINAL", tid, AuditOutcome.SUCCESS,
						details(tid, en, "act", parsed.act().name(), "bookingId", parsed.bid())));
				if (recorded.conflictReason() != null) {
					audit.record(new AuditEntry(userId, "RECEIPT_CONFLICT", "TERMINAL", tid, AuditOutcome.WARNING,
							details(tid, en, "reason", recorded.conflictReason().name(), null, null)));
				}
				yield new Result(tid, en, ReceiptStatus.ACCEPTED, null);
			}
			case DUPLICATE -> new Result(tid, en, ReceiptStatus.DUPLICATE, null);
			case CONFLICT -> reject(userId, tid, en, ReceiptRejectReason.EVENT_CONFLICT,
					"event already stored with different content");
			case UNKNOWN_BOOKING -> reject(userId, tid, en, ReceiptRejectReason.INVALID_RECEIPT,
					"bid " + parsed.bid() + " is not a booking");
		};
	}

	private static boolean signedByTerminal(ParsedReceipt receipt, RegisteredTerminal terminal) {
		ECPublicKey key;
		try {
			key = P256.parsePublicKey(terminal.publicKey());
		}
		catch (CryptoFormatException e) {
			// only possible for terminals from before V7, which are all REMOVED
			log.error("Terminal {} has an invalid public key", terminal.id());
			return false;
		}
		return EcdsaSignatures.verify(key, receipt.signingString(), receipt.sig());
	}

	/** Not stored; audited as SECURITY (§13.5). Details never contain the receipt or its signature. */
	private Result reject(long userId, Long tid, Long en, ReceiptRejectReason reason, String cause) {
		log.warn("Receipt rejected: tid {}, en {}, {} ({}), uploaded by user {}", tid, en, reason, cause, userId);
		audit.record(new AuditEntry(userId, "RECEIPT_REJECTED", "TERMINAL", tid, AuditOutcome.SECURITY,
				details(tid, en, "reason", reason.name(), null, null)));
		return new Result(tid, en, ReceiptStatus.REJECTED, reason);
	}

	private static Map<String, Object> details(Long tid, Long en, String key1, Object value1, String key2,
			Object value2) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("tid", tid);
		details.put("en", en);
		details.put(key1, value1);
		if (key2 != null) {
			details.put(key2, value2);
		}
		return details;
	}

}
