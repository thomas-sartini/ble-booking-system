package ch.hslu.blebooking.backend.booking.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import ch.hslu.blebooking.backend.booking.ReceiptConflictReason;
import ch.hslu.blebooking.backend.resource.TerminalActivity;

public interface ReceiptRepository extends JpaRepository<Receipt, UUID> {

	/** The stored event of a terminal, to tell a duplicate from a conflict (docs/api/ble-protocol.md §13.1 step 3). */
	Optional<Receipt> findByTerminalIdAndEventNumber(Long terminalId, long eventNumber);

	/** All receipts of a booking in terminal order, to apply an out-of-order end receipt (§13.2). */
	List<Receipt> findByBookingIdOrderByEventNumber(Long bookingId);

	/** Receipts of a booking with this conflict reason in terminal order, e.g. the OUT_OF_ORDER ones (§13.2). */
	List<Receipt> findByBookingIdAndConflictReasonOrderByEventNumber(Long bookingId, ReceiptConflictReason reason);

	/**
	 * Open conflicts, oldest first (GET /admin/receipt-conflicts?status=OPEN, §12.4); served by the partial index
	 * idx_receipt_open_conflicts.
	 */
	@Query("""
			SELECT r FROM Receipt r
			WHERE r.conflictReason IS NOT NULL AND r.conflictResolvedAt IS NULL
			ORDER BY r.receivedAt, r.terminalId, r.eventNumber
			""")
	List<Receipt> findOpenConflicts();

	/** Highest event number and last stored time per terminal, for the admin terminal list (§12.4). */
	@Query("""
			SELECT new ch.hslu.blebooking.backend.resource.TerminalActivity$Activity(
			    r.terminalId, MAX(r.eventNumber), MAX(r.receivedAt))
			FROM Receipt r WHERE r.terminalId IN :terminalIds GROUP BY r.terminalId
			""")
	List<TerminalActivity.Activity> activityOf(Collection<Long> terminalIds);

	/** The receipt, locked for update, so resolving it does not interleave with a reason change (§13.2). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT r FROM Receipt r WHERE r.id = :id")
	Optional<Receipt> lockById(UUID id);

	/**
	 * Highest event number of the terminal with all lower numbers stored, {@code 0} = none (§13.1 step 5). Event
	 * numbers are unique per terminal and start at 1, so in ascending order the n-th number equals n exactly up to the
	 * first gap.
	 */
	@Query(value = """
			SELECT COALESCE(MAX(event_number), 0) FROM (
			    SELECT event_number, ROW_NUMBER() OVER (ORDER BY event_number) AS position
			    FROM receipt WHERE terminal_id = :terminalId
			) numbered
			WHERE event_number = position
			""", nativeQuery = true)
	long contiguousEventNumber(Long terminalId);

}
