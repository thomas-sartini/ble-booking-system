package ch.hslu.blebooking.backend.booking.internal;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import ch.hslu.blebooking.backend.booking.BookingEndReason;
import ch.hslu.blebooking.backend.booking.BookingStatus;

/**
 * Maps the table booking. Other modules refer to it only by its id.
 */
@Entity
@Table(name = "booking")
public class Booking {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;
	@Column(name = "user_id")
	private Long userId;
	@Column(name = "resource_id")
	private Long resourceId;
	@Column(name = "start_time")
	private Instant startTime;
	@Column(name = "end_time")
	private Instant endTime;
	@Column(name = "status")
	@Enumerated(EnumType.STRING)
	private BookingStatus status;
	@Column(name = "locked_price", precision = 10, scale = 2)
	private BigDecimal lockedPrice;
	/** Set by the application at insert time (contract §4). */
	@Column(name = "created_at", updatable = false)
	private Instant createdAt;
	/** Terminal time of the CHECK_IN receipt (docs/api/ble-protocol.md §13.2). */
	@Column(name = "actual_start")
	private Instant actualStart;
	/** Terminal time of the end receipt, or the booked end for MISSING_CHECKOUT (§13.2, §13.3). */
	@Column(name = "actual_end")
	private Instant actualEnd;
	/** Set together with {@link #actualEnd}. */
	@Column(name = "end_reason")
	@Enumerated(EnumType.STRING)
	private BookingEndReason endReason;

	protected Booking() {
		// for JPA
	}

	/** A new booking in status BOOKED. */
	Booking(Long userId, Long resourceId, Instant startTime, Instant endTime, BigDecimal lockedPrice) {
		this.userId = userId;
		this.resourceId = resourceId;
		this.startTime = startTime;
		this.endTime = endTime;
		this.status = BookingStatus.BOOKED;
		this.lockedPrice = lockedPrice;
		this.createdAt = Instant.now();
	}

	/** BOOKED / NO_SHOW → CHECKED_IN with the terminal time of the CHECK_IN receipt (§13.2). */
	void checkIn(Instant actualStart) {
		this.status = BookingStatus.CHECKED_IN;
		this.actualStart = actualStart;
	}

	/** BOOKED → NO_SHOW: the end passed without a check-in (§13.3). */
	void markNoShow() {
		this.status = BookingStatus.NO_SHOW;
	}

	/** CHECKED_IN → COMPLETED (§13.2, §13.3). */
	void complete(Instant actualEnd, BookingEndReason endReason) {
		this.status = BookingStatus.COMPLETED;
		this.actualEnd = actualEnd;
		this.endReason = endReason;
	}

	/** #222: a later end with the price for the new duration; the caller checks that extending is allowed. */
	void extend(Instant newEndTime, BigDecimal newLockedPrice) {
		this.endTime = newEndTime;
		this.lockedPrice = newLockedPrice;
	}

	/** D12: the caller checks that cancelling is allowed. */
	void cancel() {
		this.status = BookingStatus.CANCELLED;
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public Long getResourceId() {
		return resourceId;
	}

	public Instant getStartTime() {
		return startTime;
	}

	public Instant getEndTime() {
		return endTime;
	}

	public BookingStatus getStatus() {
		return status;
	}

	public BigDecimal getLockedPrice() {
		return lockedPrice;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getActualStart() {
		return actualStart;
	}

	public Instant getActualEnd() {
		return actualEnd;
	}

	public BookingEndReason getEndReason() {
		return endReason;
	}

}
