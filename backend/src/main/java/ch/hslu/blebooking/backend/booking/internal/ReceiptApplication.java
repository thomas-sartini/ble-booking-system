package ch.hslu.blebooking.backend.booking.internal;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.ReceiptConflictReason;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.device.DeviceDirectory;

/**
 * Applies a stored receipt to its booking (docs/api/ble-protocol.md §13.1 step 4, §13.2). A booking problem never
 * rejects the receipt; it sets the receipt's conflict reason instead.
 * <p>
 * Runs in the transaction that stored the receipt, with the booking row locked by the caller, so receipts of one
 * booking are applied one after the other even when couriers upload them at the same time.
 * <p>
 * An end receipt (CHECK_OUT / AUTO_END) that arrives before the CHECK_IN of its booking is kept as OUT_OF_ORDER.
 * Every CHECK_IN of the booking applies the waiting end receipts again in terminal order, with the same rules.
 */
@Service
class ReceiptApplication {

	private static final Logger log = LoggerFactory.getLogger(ReceiptApplication.class);

	private final ReceiptRepository receipts;
	private final DeviceDirectory devices;
	private final ApplicationEventPublisher events;
	private final AuditTrail audit;

	ReceiptApplication(ReceiptRepository receipts, DeviceDirectory devices, ApplicationEventPublisher events,
			AuditTrail audit) {
		this.receipts = receipts;
		this.devices = devices;
		this.events = events;
		this.audit = audit;
	}

	/** Applies a receipt that was just stored; {@code booking} is its booking, locked. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void applyNew(Booking booking, Receipt receipt, long uploaderId) {
		apply(booking, receipt, uploaderId);
		if (receipt.getType() == ReceiptType.CHECK_IN) {
			for (Receipt waiting : receipts.findByBookingIdAndConflictReasonOrderByEventNumber(booking.getId(),
					ReceiptConflictReason.OUT_OF_ORDER)) {
				apply(booking, waiting, uploaderId);
			}
		}
	}

	/**
	 * Every new or changed conflict reason is audited as RECEIPT_CONFLICT / WARNING (§13.5), with the courier whose
	 * upload caused it; for a waiting end receipt that is the courier of the CHECK_IN.
	 */
	private void apply(Booking booking, Receipt receipt, long uploaderId) {
		ReceiptConflictReason reason;
		if (!devices.isKeyOfUser(receipt.getDeviceKeyId(), booking.getUserId())) {
			reason = ReceiptConflictReason.WRONG_DEVICE; // booking unchanged
		}
		else {
			reason = receipt.getType() == ReceiptType.CHECK_IN ? checkIn(booking, receipt) : end(booking, receipt);
			if (reason == null && receipt.getTimeQuality() == TimeQuality.UNTRUSTED) {
				reason = ReceiptConflictReason.UNTRUSTED_TIME;
			}
		}
		if (receipt.updateConflict(reason) && reason != null) {
			log.info("Receipt tid {} en {} for booking {}: {}", receipt.getTerminalId(), receipt.getEventNumber(),
					booking.getId(), reason);
			audit.record(new AuditEntry(uploaderId, "RECEIPT_CONFLICT", "TERMINAL", receipt.getTerminalId(),
					AuditOutcome.WARNING, Map.of("tid", receipt.getTerminalId(), "en", receipt.getEventNumber(),
							"reason", reason.name())));
		}
	}

	private static ReceiptConflictReason checkIn(Booking booking, Receipt receipt) {
		return switch (booking.getStatus()) {
			case BOOKED -> {
				booking.checkIn(receipt.getReceiptTime());
				yield null;
			}
			case NO_SHOW -> {
				booking.checkIn(receipt.getReceiptTime());
				yield ReceiptConflictReason.LATE_SYNC;
			}
			case CANCELLED -> ReceiptConflictReason.BOOKING_CANCELLED;
			case CHECKED_IN, COMPLETED -> ReceiptConflictReason.ALREADY_STARTED;
		};
	}

	private ReceiptConflictReason end(Booking booking, Receipt receipt) {
		return switch (booking.getStatus()) {
			case CHECKED_IN -> {
				boolean auto = receipt.getType() == ReceiptType.AUTO_END;
				booking.complete(receipt.getReceiptTime(), auto ? BookingEndReason.AUTO_END : BookingEndReason.CHECK_OUT);
				events.publishEvent(new BookingFinished(booking.getId(), BookingStatus.COMPLETED,
						booking.getActualStart(), booking.getActualEnd(), booking.getEndReason()));
				yield auto ? ReceiptConflictReason.AUTO_END : null;
			}
			case BOOKED, NO_SHOW -> ReceiptConflictReason.OUT_OF_ORDER;
			case COMPLETED -> booking.getEndReason() == BookingEndReason.MISSING_CHECKOUT
					? ReceiptConflictReason.LATE_CHECKOUT
					: ReceiptConflictReason.ALREADY_ENDED;
			case CANCELLED -> ReceiptConflictReason.BOOKING_CANCELLED;
		};
	}

}
