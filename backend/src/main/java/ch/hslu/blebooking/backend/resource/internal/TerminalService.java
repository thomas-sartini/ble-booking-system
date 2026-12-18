package ch.hslu.blebooking.backend.resource.internal;

import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.common.crypto.BleTicketKeys;
import ch.hslu.blebooking.backend.common.crypto.CryptoFormatException;
import ch.hslu.blebooking.backend.common.crypto.P256;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.ActiveTerminal;
import ch.hslu.blebooking.backend.resource.ProvisioningBundle;
import ch.hslu.blebooking.backend.resource.RegisterTerminalRequest;
import ch.hslu.blebooking.backend.resource.RegisteredTerminal;
import ch.hslu.blebooking.backend.resource.TerminalActivity;
import ch.hslu.blebooking.backend.resource.TerminalAdministration;
import ch.hslu.blebooking.backend.resource.TerminalDirectory;
import ch.hslu.blebooking.backend.resource.TerminalDto;
import ch.hslu.blebooking.backend.resource.TerminalStatus;
import ch.hslu.blebooking.backend.resource.UpdateTerminalStatusRequest;

/**
 * Terminal registration, provisioning bundle and status changes (docs/api/ble-protocol.md §12.4, §15) and the
 * terminal lookup for other modules.
 * <p>
 * One not-REMOVED terminal per resource (D-S8) is guaranteed by the partial unique index of V7. A registration locks
 * the resource row first, so concurrent registrations for the same resource run one after the other and the second
 * one gets {@code TERMINAL_EXISTS} instead of a constraint violation.
 */
@Service
class TerminalService implements TerminalAdministration, TerminalDirectory {

	private static final Logger log = LoggerFactory.getLogger(TerminalService.class);

	private final TerminalRepository terminals;
	private final ResourceRepository resources;
	private final BleTicketKeys backendKeys;
	private final AuditTrail audit;
	private final TerminalActivity activity;

	TerminalService(TerminalRepository terminals, ResourceRepository resources, BleTicketKeys backendKeys,
			AuditTrail audit, TerminalActivity activity) {
		this.terminals = terminals;
		this.resources = resources;
		this.backendKeys = backendKeys;
		this.audit = audit;
		this.activity = activity;
	}

	@Override
	@Transactional
	public ProvisioningBundle register(long adminUserId, RegisterTerminalRequest request) {
		if (request == null || request.resourceId() == null) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "resourceId is required.");
		}
		String publicKey = P256.encodePublicKeyB64u(validPublicKey(request.publicKey()));
		long resourceId = request.resourceId();

		resources.lockById(resourceId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Resource not found."));
		if (terminals.existsByResourceIdAndStatusNot(resourceId, TerminalStatus.REMOVED)) {
			throw new ApiException(ErrorCode.TERMINAL_EXISTS,
					"The resource already has a terminal. Remove it first to register a replacement.");
		}

		Instant now = Instant.now();
		Terminal terminal = terminals.save(
				new Terminal(resourceId, publicKey, TerminalStatus.ACTIVE, now.truncatedTo(ChronoUnit.MICROS)));
		log.info("Terminal {} registered for resource {}", terminal.getId(), resourceId);
		audited(adminUserId, "TERMINAL_REGISTERED", terminal);
		return bundle(terminal, now);
	}

	@Override
	@Transactional(readOnly = true)
	public List<TerminalDto> list() {
		List<Terminal> all = terminals.findAllByOrderByCreatedAtDescIdDesc();
		Map<Long, String> names = resources.findAllById(all.stream().map(Terminal::getResourceId).distinct().toList())
			.stream()
			.collect(Collectors.toMap(Resource::getId, Resource::getName));
		Map<Long, TerminalActivity.Activity> activities = activity.forTerminals(all.stream().map(Terminal::getId).toList())
			.stream()
			.collect(Collectors.toMap(TerminalActivity.Activity::terminalId, a -> a));
		return all.stream().map(t -> toDto(t, names.get(t.getResourceId()), activities.get(t.getId()))).toList();
	}

	@Override
	@Transactional
	public TerminalDto updateStatus(long adminUserId, long terminalId, UpdateTerminalStatusRequest request) {
		TerminalStatus target = parseStatus(request);
		Terminal terminal = terminals.findById(terminalId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Terminal not found."));
		TerminalStatus current = terminal.getStatus();
		if (current != target) {
			if (current == TerminalStatus.REMOVED) {
				throw new ApiException(ErrorCode.VALIDATION_ERROR,
						"A removed terminal cannot be changed. Register a new terminal instead.");
			}
			terminal.setStatus(target);
			log.info("Terminal {} status changed from {} to {}", terminalId, current, target);
			audited(adminUserId, "TERMINAL_STATUS_CHANGED", terminal);
		}
		String resourceName = resources.findById(terminal.getResourceId()).map(Resource::getName).orElse(null);
		TerminalActivity.Activity last = activity.forTerminals(List.of(terminalId)).stream().findFirst().orElse(null);
		return toDto(terminal, resourceName, last);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<ActiveTerminal> findActiveByResource(long resourceId) {
		return terminals.findFirstByResourceIdAndStatus(resourceId, TerminalStatus.ACTIVE)
			.map(t -> new ActiveTerminal(t.getId(), t.getResourceId(), t.getPublicKey()));
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<RegisteredTerminal> findById(long terminalId) {
		return terminals.findById(terminalId)
			.map(t -> new RegisteredTerminal(t.getId(), t.getResourceId(), t.getPublicKey(), t.getStatus()));
	}

	/** Audit log entry (§13.5): tid, resourceId, status; never the public key. */
	private void audited(long adminUserId, String action, Terminal terminal) {
		audit.record(new AuditEntry(adminUserId, action, "TERMINAL", terminal.getId(), AuditOutcome.SUCCESS,
				Map.of("tid", terminal.getId(), "resourceId", terminal.getResourceId(), "status",
						terminal.getStatus().name())));
	}

	private ProvisioningBundle bundle(Terminal terminal, Instant now) {
		List<ProvisioningBundle.BackendKey> keys = backendKeys.all()
			.stream()
			.map(k -> new ProvisioningBundle.BackendKey(k.kid(), k.publicKeyB64u()))
			.toList();
		return new ProvisioningBundle(terminal.getId(), terminal.getResourceId(), keys, now.getEpochSecond());
	}

	private static TerminalStatus parseStatus(UpdateTerminalStatusRequest request) {
		String status = request == null ? null : request.status();
		if (status != null) {
			for (TerminalStatus candidate : TerminalStatus.values()) {
				if (candidate.name().equals(status)) {
					return candidate;
				}
			}
		}
		throw new ApiException(ErrorCode.VALIDATION_ERROR, "status must be ACTIVE, INACTIVE or REMOVED.");
	}

	private static ECPublicKey validPublicKey(String publicKey) {
		try {
			return P256.parsePublicKey(publicKey);
		}
		catch (CryptoFormatException e) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR,
					"publicKey must be a P-256 public key, SEC1 uncompressed, base64url without padding.");
		}
	}

	/** {@code last} null = no stored receipts yet. */
	private static TerminalDto toDto(Terminal terminal, String resourceName, TerminalActivity.Activity last) {
		String fingerprint = fingerprint(terminal.getPublicKey());
		return new TerminalDto(terminal.getId(), terminal.getResourceId(), resourceName, terminal.getStatus(),
				fingerprint, last == null ? null : last.lastEventNumber(), last == null ? null : last.lastReceiptAt(),
				terminal.getCreatedAt());
	}

	/** Same computation as a dkid; {@code null} for a key that is not valid (only legacy rows before V7). */
	private static String fingerprint(String publicKey) {
		try {
			return P256.keyId(P256.parsePublicKey(publicKey));
		}
		catch (CryptoFormatException e) {
			return null;
		}
	}

}
