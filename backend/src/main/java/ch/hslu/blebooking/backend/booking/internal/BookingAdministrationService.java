package ch.hslu.blebooking.backend.booking.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.AdminBookingDto;
import ch.hslu.blebooking.backend.booking.AdminBookingFilter;
import ch.hslu.blebooking.backend.booking.BookingAdministration;
import ch.hslu.blebooking.backend.booking.BookingOwner;
import ch.hslu.blebooking.backend.booking.BookingResource;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.common.paging.PageResult;
import ch.hslu.blebooking.backend.common.paging.Paging;
import ch.hslu.blebooking.backend.user.UserDto;
import ch.hslu.blebooking.backend.user.UserManagementService;

/**
 * Lists the bookings of all users for admins (FR-04.05). Owners and resources of a page are looked up in one call
 * each. Admins can also cancel any booking (#225), with the same rules as the owner.
 */
@Service
class BookingAdministrationService implements BookingAdministration {

	private static final Sort LATEST_START_FIRST = Sort.by(Sort.Order.desc("startTime"), Sort.Order.desc("id"));

	private final BookingRepository bookingRepository;
	private final BookingMapper mapper;
	private final UserManagementService users;
	private final BookingCancellation cancellation;
	private final AuditTrail audit;

	BookingAdministrationService(BookingRepository bookingRepository, BookingMapper mapper,
			UserManagementService users, BookingCancellation cancellation, AuditTrail audit) {
		this.bookingRepository = bookingRepository;
		this.mapper = mapper;
		this.users = users;
		this.cancellation = cancellation;
		this.audit = audit;
	}

	@Override
	@Transactional(readOnly = true)
	public PageResult<AdminBookingDto> search(AdminBookingFilter filter, int page, int size) {
		var request = Paging.request(page, size, LATEST_START_FIRST);
		Paging.checkRange(filter.from(), filter.to());
		return PageResult.of(bookingRepository.findAll(matching(filter), request), this::toDtos);
	}

	/** Audited as BOOKING_CANCELLED_BY_ADMIN (adminId, bookingId, ownerId) only if the booking was really cancelled. */
	@Override
	@Transactional
	public void cancel(long bookingId, long adminUserId) {
		Booking booking = bookingRepository.lockById(bookingId)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Booking not found"));
		if (cancellation.cancelLocked(booking)) {
			audit.record(new AuditEntry(adminUserId, "BOOKING_CANCELLED_BY_ADMIN", "BOOKING", bookingId,
					AuditOutcome.SUCCESS,
					Map.of("adminId", adminUserId, "bookingId", bookingId, "ownerId", booking.getUserId())));
		}
	}

	private static Specification<Booking> matching(AdminBookingFilter f) {
		return (root, query, cb) -> {
			List<Predicate> where = new ArrayList<>();
			if (f.status() != null) {
				where.add(cb.equal(root.get("status"), f.status()));
			}
			if (f.resourceId() != null) {
				where.add(cb.equal(root.get("resourceId"), f.resourceId()));
			}
			// overlap with [from, to), like the availability grid
			if (f.from() != null) {
				where.add(cb.greaterThan(root.get("endTime"), f.from()));
			}
			if (f.to() != null) {
				where.add(cb.lessThan(root.get("startTime"), f.to()));
			}
			return cb.and(where.toArray(Predicate[]::new));
		};
	}

	private List<AdminBookingDto> toDtos(List<Booking> bookings) {
		Map<Long, BookingResource> resources = mapper.resources(bookings);
		Map<Long, UserDto> owners = users
			.getUsersByIds(bookings.stream().map(Booking::getUserId).distinct().toList()).stream()
			.collect(Collectors.toMap(UserDto::id, Function.identity()));
		return bookings.stream().map(b -> {
			UserDto u = owners.get(b.getUserId());
			BookingOwner owner = u == null ? new BookingOwner(b.getUserId(), null, null)
					: new BookingOwner(u.id(), u.username(), u.email());
			return new AdminBookingDto(b.getId(), owner, resources.get(b.getResourceId()),
					mapper.local(b.getStartTime()), mapper.local(b.getEndTime()), b.getStatus(),
					BookingMapper.price(b), BookingMapper.CURRENCY, mapper.local(b.getCreatedAt()),
					mapper.local(b.getActualStart()), mapper.local(b.getActualEnd()), b.getEndReason());
		}).toList();
	}

}
