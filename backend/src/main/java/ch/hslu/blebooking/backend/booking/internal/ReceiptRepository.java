package ch.hslu.blebooking.backend.booking.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import ch.hslu.blebooking.backend.booking.ReceiptConflictReason;

public interface ReceiptRepository extends JpaRepository<Receipt, UUID> {

	/** The stored event of a terminal, to tell a duplicate from a conflict (docs/api/ble-protocol.md §13.1 step 3). */
	Optional<Receipt> findByTerminalIdAndEventNumber(Long terminalId, long eventNumber);

	/** All receipts of a booking in terminal order, to apply an out-of-order end receipt (§13.2). */
	List<Receipt> findByBookingIdOrderByEventNumber(Long bookingId);

	/** Receipts of a booking with this conflict reason in terminal order, e.g. the OUT_OF_ORDER ones (§13.2). */
	List<Receipt> findByBookingIdAndConflictReasonOrderByEventNumber(Long bookingId, ReceiptConflictReason reason);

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
