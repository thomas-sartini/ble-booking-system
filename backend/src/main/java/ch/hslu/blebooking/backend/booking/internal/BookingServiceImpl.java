package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingConfirmed;
import ch.hslu.blebooking.backend.booking.BookingExtended;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingResource;
import ch.hslu.blebooking.backend.booking.BookingService;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.CreateBookingRequest;
import ch.hslu.blebooking.backend.booking.ExtendBookingRequest;
import ch.hslu.blebooking.backend.booking.OwnedBooking;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.ResourceCatalog;
import ch.hslu.blebooking.backend.resource.ResourceDetails;
import ch.hslu.blebooking.backend.resource.WeeklyWindow;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Creates, lists, extends and cancels bookings (docs/api/booking-api.md §4). Overlaps are handled by
 * {@link BookingWriter}. The current time comes from the application {@link Clock}.
 */
@Service
class BookingServiceImpl implements BookingService {

	private final BookingRepository bookingRepository;
	private final ResourceCatalog catalog;
	private final UserAuthService userAuthService;
	private final BookingRules rules;
	private final BookingWriter writer;
	private final BookingMapper mapper;
	private final ApplicationEventPublisher events;
	private final BookingCancellation cancellation;
	private final AuditTrail audit;
	private final Clock clock;

	BookingServiceImpl(BookingRepository bookingRepository, ResourceCatalog catalog, UserAuthService userAuthService,
			BookingRules rules, BookingWriter writer, BookingMapper mapper, ApplicationEventPublisher events,
			BookingCancellation cancellation, AuditTrail audit, Clock clock) {
		this.bookingRepository = bookingRepository;
		this.catalog = catalog;
		this.userAuthService = userAuthService;
		this.rules = rules;
		this.writer = writer;
		this.mapper = mapper;
		this.events = events;
		this.cancellation = cancellation;
		this.audit = audit;
		this.clock = clock;
	}

	// --- create ---

	@Override
	@Transactional
	public BookingDto create(CreateBookingRequest request, long userId, String role) {
		Instant now = clock.instant();

		// 1. account still ACTIVE (a token stays valid for up to 15 minutes after a deactivation)
		requireActiveAccount(userId);

		// 2. request on its own: complete, end > start, duration (D7), future and within horizon (D8)
		if (request == null || request.resourceId() == null || request.start() == null || request.end() == null) {
			throw validation("resourceId, start and end are required.");
		}
		Instant start = request.start().toInstant();
		Instant end = request.end().toInstant();
		Duration duration = checkInterval(start, end, now);

		// 3. - 6. resource visible, window and grid, still ACTIVE (locked until commit)
		ResourceDetails resource = checkResource(request.resourceId(), role, start, end, duration);

		// 7. no blocking overlap (D10), enforced by the database
		Booking booking = writer.insert(new Booking(userId, resource.id(), start, end,
				BookingWriter.price(resource.pricePerHour(), duration)));

		audit.record(BookingWriter.created(booking, userId, false));
		events.publishEvent(new BookingConfirmed(booking.getId()));
		return mapper.toDto(booking, bookingResource(resource), now);
	}

	// --- extend (#222) ---

	/**
	 * Audited as BOOKING_EXTENDED (bookingId, oldEnd, newEnd, oldPrice, newPrice).
	 * <p>
	 * Lock order is resource, then booking, like deactivating a resource (FR-03.02), so the two cannot deadlock. The
	 * checks are therefore made on an unlocked snapshot first and the booking-specific ones are repeated on the
	 * locked row, which a concurrent cancel, extension or check-in may have changed in between.
	 */
	@Override
	@Transactional
	public BookingDto extend(long bookingId, ExtendBookingRequest request, long userId, String role) {
		Instant now = clock.instant();

		requireActiveAccount(userId);
		if (request == null || request.end() == null) {
			throw validation("end is required.");
		}
		Instant newEnd = request.end().toInstant();

		BookingRef ref = bookingRepository.findRef(bookingId, userId).orElseThrow(BookingServiceImpl::notFound);
		checkExtension(ref.status(), ref.startTime(), ref.endTime(), newEnd, now);

		// the same checks as create() for the new interval; the start stays the same
		Duration duration = checkInterval(ref.startTime(), newEnd, now);
		ResourceDetails resource = checkResource(ref.resourceId(), role, ref.startTime(), newEnd, duration);

		// the row lock serialises concurrent extensions and cancellations of this booking
		Booking booking = bookingRepository.findForUpdate(bookingId, userId).orElseThrow(BookingServiceImpl::notFound);
		checkExtension(booking.getStatus(), booking.getStartTime(), booking.getEndTime(), newEnd, now);

		Instant oldEnd = booking.getEndTime();
		String oldPrice = BookingMapper.price(booking);
		booking.extend(newEnd, BookingWriter.price(resource.pricePerHour(), duration));
		// no blocking overlap with the longer interval (D10), enforced by the database for the UPDATE as well
		writer.update(booking);

		audit.record(new AuditEntry(userId, "BOOKING_EXTENDED", "BOOKING", bookingId, AuditOutcome.SUCCESS,
				Map.of("bookingId", bookingId, "oldEnd", oldEnd.toString(), "newEnd", newEnd.toString(),
						"oldPrice", oldPrice, "newPrice", BookingMapper.price(booking))));
		events.publishEvent(new BookingExtended(bookingId)); // FR-07.01: the owner gets an email
		return mapper.toDto(booking, bookingResource(resource), now);
	}

	/** Status and change window (D12), then only a later end. */
	private void checkExtension(BookingStatus status, Instant start,
			Instant currentEnd, Instant newEnd, Instant now) {
		rules.requireChangeable(status, start, now);
		if (!newEnd.isAfter(currentEnd)) {
			throw validation("The new end must be after the current end.");
		}
	}

	// --- checks shared by create and extend ---

	private void requireActiveAccount(long userId) {
		boolean active = userAuthService.findById(userId)
			.map(u -> u.status() == UserStatus.ACTIVE)
			.orElse(false);
		if (!active) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your account is not active.");
		}
	}

	/** end > start, duration (D7), start in the future and within the horizon (D8). */
	private Duration checkInterval(Instant start, Instant end, Instant now) {
		if (!end.isAfter(start)) {
			throw validation("end must be after start.");
		}
		Duration duration = Duration.between(start, end);
		if (duration.compareTo(rules.slot()) < 0) {
			throw validation("A booking must last at least " + rules.slotMinutes() + " minutes.");
		}
		if (duration.compareTo(rules.maxDuration()) > 0) {
			throw validation("A booking must not last longer than " + rules.maxDuration().toMinutes() + " minutes.");
		}
		if (rules.isPast(start, now)) {
			throw validation("The start must be in the future.");
		}
		if (rules.beyondHorizon(start, now)) {
			throw validation("The start is too far in the future.");
		}
		return duration;
	}

	/**
	 * Resource visible to the role (D4), slot grid and one eligible window (D3, D6, D7), and still ACTIVE until
	 * commit: deactivating the resource waits for this transaction (FR-03.02).
	 */
	private ResourceDetails checkResource(long resourceId, String role, Instant start, Instant end,
			Duration duration) {
		ResourceDetails resource = catalog.findVisible(resourceId, role)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Resource not found"));
		checkWindow(resource.windows(), start, end, duration);
		if (!catalog.lockActive(resource.id())) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Resource not found");
		}
		return resource;
	}

	private static BookingResource bookingResource(ResourceDetails resource) {
		return new BookingResource(resource.id(), resource.name(), resource.type(), resource.position());
	}

	/**
	 * A window matches if it is on the start's weekday and contains the start. The start must lie on that
	 * window's grid and the duration must be a multiple of the slot size, so the end is on the grid as well.
	 */
	private void checkWindow(List<WeeklyWindow> windows, Instant start, Instant end, Duration duration) {
		ZonedDateTime localStart = start.atZone(rules.zone());
		ZonedDateTime localEnd = end.atZone(rules.zone());
		LocalDate date = localStart.toLocalDate();
		LocalTime startTime = localStart.toLocalTime();

		List<WeeklyWindow> matching = windows.stream()
			.filter(w -> w.dayOfWeek() == date.getDayOfWeek())
			.filter(w -> !startTime.isBefore(w.start()) && startTime.isBefore(w.end()))
			.toList();
		if (matching.isEmpty()) {
			throw outsideAvailability();
		}

		boolean wholeSlots = duration.toNanos() % rules.slot().toNanos() == 0;
		List<WeeklyWindow> onGrid = matching.stream()
			.filter(w -> wholeSlots && rules.onGrid(w, startTime))
			.toList();
		if (onGrid.isEmpty()) {
			throw validation("Start and end must lie on the " + rules.slotMinutes() + "-minute slot grid.");
		}

		boolean inside = localEnd.toLocalDate().equals(date)
				&& onGrid.stream().anyMatch(w -> !localEnd.toLocalTime().isAfter(w.end()));
		if (!inside) {
			throw outsideAvailability();
		}
	}

	// --- read ---

	@Override
	@Transactional(readOnly = true)
	public List<BookingDto> list(long userId, String scope) {
		Instant now = clock.instant();
		Map<Boolean, List<Booking>> byUpcoming = bookingRepository.findByUserId(userId).stream()
			.collect(Collectors.partitioningBy(b -> isUpcoming(b, now)));
		List<Booking> upcoming = byUpcoming.get(true).stream()
			.sorted(Comparator.comparing(Booking::getStartTime).thenComparing(Booking::getId))
			.toList();
		List<Booking> past = byUpcoming.get(false).stream()
			.sorted(Comparator.comparing(Booking::getStartTime).thenComparing(Booking::getId).reversed())
			.toList();

		List<Booking> result = switch (scope == null ? "" : scope) {
			case "upcoming" -> upcoming;
			case "past" -> past;
			case "all" -> Stream.concat(upcoming.stream(), past.stream()).toList();
			default -> throw validation("scope must be one of: upcoming, past, all.");
		};
		return mapper.toDtos(result, now);
	}

	@Override
	@Transactional(readOnly = true)
	public BookingDto get(long bookingId, long userId) {
		Booking booking = bookingRepository.findByIdAndUserId(bookingId, userId).orElseThrow(BookingServiceImpl::notFound);
		return mapper.toDtos(List.of(booking), clock.instant()).getFirst();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<OwnedBooking> findById(long bookingId) {
		return bookingRepository.findById(bookingId)
			.map(b -> new OwnedBooking(b.getUserId(), mapper.toDtos(List.of(b), clock.instant()).getFirst()));
	}

	/** Upcoming = not ended yet and still blocking (contract §4, GET /bookings). */
	private static boolean isUpcoming(Booking b, Instant now) {
		return b.getEndTime().isAfter(now) && BookingRules.BLOCKING.contains(b.getStatus());
	}

	// --- cancel ---

	/** Audited as BOOKING_CANCELLED (bookingId, resourceId) only if the booking was really cancelled (FR-07.03). */
	@Override
	@Transactional
	public void cancel(long bookingId, long userId) {
		// the row lock serialises concurrent cancellations, so only one of them publishes an event
		Booking booking = bookingRepository.findForUpdate(bookingId, userId).orElseThrow(BookingServiceImpl::notFound);
		if (cancellation.cancelLocked(booking)) { // D12: idempotent if already CANCELLED
			audit.record(new AuditEntry(userId, "BOOKING_CANCELLED", "BOOKING", bookingId, AuditOutcome.SUCCESS,
					Map.of("bookingId", bookingId, "resourceId", booking.getResourceId())));
		}
	}

	private static ApiException validation(String detail) {
		return new ApiException(ErrorCode.VALIDATION_ERROR, detail);
	}

	private static ApiException outsideAvailability() {
		return new ApiException(ErrorCode.OUTSIDE_AVAILABILITY, "This time is not bookable for you.");
	}

	private static ApiException notFound() {
		return new ApiException(ErrorCode.NOT_FOUND, "Booking not found");
	}

}
