package ch.hslu.blebooking.backend.booking.internal;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import ch.hslu.blebooking.backend.booking.ReceiptConflictReason;
import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;

/**
 * Maps the table receipt: one signed terminal event (docs/api/ble-protocol.md §9.6, §13.6), unique per terminal and
 * event number. Other modules refer to it only by its id.
 * <p>
 * Fields stored as columns are the ones the backend queries; {@code raw} keeps the receipt exactly as uploaded, so
 * the signature can be checked again and a duplicate can be compared with the stored one (§13.1 step 3).
 */
@Entity
@Table(name = "receipt")
public class Receipt {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(name = "booking_id", updatable = false)
	private Long bookingId;
	@Column(name = "terminal_id", updatable = false)
	private Long terminalId;
	/** {@code en} */
	@Column(name = "event_number", updatable = false)
	private long eventNumber;
	/** {@code act} */
	@Column(name = "type", updatable = false)
	@Enumerated(EnumType.STRING)
	private ReceiptType type;
	/** {@code op}; null for AUTO_END ({@code "-"}). */
	@Column(name = "operation_id", updatable = false)
	private UUID operationId;
	/** {@code jti}; set only for CHECK_IN. */
	@Column(name = "ticket_jti", updatable = false)
	private UUID ticketJti;
	/** {@code dkid} */
	@Column(name = "device_key_id", updatable = false)
	private String deviceKeyId;
	/** {@code ts}: terminal time of the event. */
	@Column(name = "receipt_time", updatable = false)
	private Instant receiptTime;
	/** {@code tq} */
	@Column(name = "time_quality", updatable = false)
	@Convert(converter = TimeQualityConverter.class)
	@JdbcTypeCode(SqlTypes.CHAR)
	private TimeQuality timeQuality;
	/** {@code sig}, b64u. */
	@Column(name = "signature", updatable = false)
	private String signature;
	/** The receipt JSON as uploaded. */
	@Column(name = "raw", updatable = false)
	@JdbcTypeCode(SqlTypes.JSON)
	private String raw;
	/** Set by the application at insert time. */
	@Column(name = "received_at", updatable = false)
	private Instant receivedAt;
	@Column(name = "conflict_reason")
	@Enumerated(EnumType.STRING)
	private ReceiptConflictReason conflictReason;
	@Column(name = "conflict_resolved_at")
	private Instant conflictResolvedAt;

	protected Receipt() {
		// for JPA
	}

	/** A new receipt without conflict. The caller has checked the signature and the format (§13.1). */
	Receipt(Long bookingId, Long terminalId, long eventNumber, ReceiptType type, UUID operationId, UUID ticketJti,
			String deviceKeyId, Instant receiptTime, TimeQuality timeQuality, String signature, String raw,
			Instant receivedAt) {
		this.bookingId = bookingId;
		this.terminalId = terminalId;
		this.eventNumber = eventNumber;
		this.type = type;
		this.operationId = operationId;
		this.ticketJti = ticketJti;
		this.deviceKeyId = deviceKeyId;
		this.receiptTime = receiptTime;
		this.timeQuality = timeQuality;
		this.signature = signature;
		this.raw = raw;
		this.receivedAt = receivedAt;
	}

	/** A new receipt from a checked upload, received now. */
	static Receipt of(TerminalReceipt receipt, Instant receivedAt) {
		return new Receipt(receipt.bookingId(), receipt.terminalId(), receipt.eventNumber(), receipt.type(),
				receipt.operationId(), receipt.ticketJti(), receipt.deviceKeyId(), receipt.receiptTime(),
				receipt.timeQuality(), receipt.signature(), receipt.raw(), receivedAt);
	}

	/**
	 * Whether the upload carries the same signed content as this stored event (§13.1 step 3). Terminal and event number
	 * are equal by lookup and {@code rid} is the terminal's resource. The signature is not compared: both were verified
	 * with the terminal key, and the same content may come with another valid encoding (high-S, §3.3).
	 */
	boolean hasSameContentAs(TerminalReceipt other) {
		return Objects.equals(bookingId, other.bookingId())
				&& type == other.type()
				&& Objects.equals(operationId, other.operationId())
				&& Objects.equals(ticketJti, other.ticketJti())
				&& Objects.equals(deviceKeyId, other.deviceKeyId())
				&& Objects.equals(receiptTime, other.receiptTime())
				&& timeQuality == other.timeQuality();
	}

	/**
	 * Sets the conflict reason, {@code null} = none. A changed reason is a new conflict for the admin, so an earlier
	 * resolution is dropped; e.g. OUT_OF_ORDER becomes none or AUTO_END once the CHECK_IN arrives (§13.2).
	 * @return whether the reason changed
	 */
	boolean updateConflict(ReceiptConflictReason reason) {
		if (reason == conflictReason) {
			return false;
		}
		this.conflictReason = reason;
		this.conflictResolvedAt = null;
		return true;
	}

	/**
	 * Marks the conflict as resolved by an admin (§12.4). Only a receipt with a conflict reason can be resolved; an
	 * already resolved one keeps its time.
	 * @return whether it was open before
	 */
	boolean resolveConflict(Instant now) {
		if (conflictReason == null) {
			throw new IllegalStateException("receipt has no conflict");
		}
		if (conflictResolvedAt != null) {
			return false;
		}
		this.conflictResolvedAt = now;
		return true;
	}

	public UUID getId() {
		return id;
	}

	public Long getBookingId() {
		return bookingId;
	}

	public Long getTerminalId() {
		return terminalId;
	}

	public long getEventNumber() {
		return eventNumber;
	}

	public ReceiptType getType() {
		return type;
	}

	public UUID getOperationId() {
		return operationId;
	}

	public UUID getTicketJti() {
		return ticketJti;
	}

	public String getDeviceKeyId() {
		return deviceKeyId;
	}

	public Instant getReceiptTime() {
		return receiptTime;
	}

	public TimeQuality getTimeQuality() {
		return timeQuality;
	}

	public String getSignature() {
		return signature;
	}

	public String getRaw() {
		return raw;
	}

	public Instant getReceivedAt() {
		return receivedAt;
	}

	public ReceiptConflictReason getConflictReason() {
		return conflictReason;
	}

	public Instant getConflictResolvedAt() {
		return conflictResolvedAt;
	}

}
