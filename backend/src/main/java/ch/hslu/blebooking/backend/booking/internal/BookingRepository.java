package ch.hslu.blebooking.backend.booking.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import ch.hslu.blebooking.backend.booking.BookingStatus;

public interface BookingRepository extends JpaRepository<Booking, Long>, JpaSpecificationExecutor<Booking> {

	/** Bookings of a resource in the given statuses that overlap [rangeStart, rangeEnd). */
	List<Booking> findByResourceIdAndStatusInAndStartTimeBeforeAndEndTimeAfter(Long resourceId,
			Collection<BookingStatus> statuses, Instant rangeEnd, Instant rangeStart);

	List<Booking> findByUserId(Long userId);

	Optional<Booking> findByIdAndUserId(Long id, Long userId);

	/**
	 * The fields needed to check an extension before any lock is taken, as a plain value: the entity is not loaded
	 * into the persistence context, so the following {@link #findForUpdate} reads the current row.
	 */
	@Query("select new ch.hslu.blebooking.backend.booking.internal.BookingRef(b.resourceId, b.startTime, b.endTime, b.status) from Booking b where b.id = :id and b.userId = :userId")
	Optional<BookingRef> findRef(Long id, Long userId);

	/** Same as {@link #findByIdAndUserId}, but locks the row until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Booking b where b.id = :id and b.userId = :userId")
	Optional<Booking> findForUpdate(Long id, Long userId);

	/** Locks the booking row until the transaction ends, whoever owns it (receipts, §13.1 step 4). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Booking b where b.id = :id")
	Optional<Booking> lockById(Long id);

	/** Locks the BOOKED bookings of the resource that start after {@code after}, e.g. to cancel them (FR-03.02). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Booking b where b.resourceId = :resourceId and b.status = ch.hslu.blebooking.backend.booking.BookingStatus.BOOKED and b.startTime > :after order by b.id")
	List<Booking> lockFutureBooked(Long resourceId, Instant after);

	/** Ids of bookings in a status whose end is before the given time, oldest end first (jobs of §13.3). */
	@Query("select b.id from Booking b where b.status = :status and b.endTime < :endBefore order by b.endTime, b.id")
	List<Long> findIdsByStatusAndEndTimeBefore(BookingStatus status, Instant endBefore, Limit limit);

}
