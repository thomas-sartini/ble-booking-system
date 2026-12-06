package ch.hslu.blebooking.backend.booking.internal;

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

import ch.hslu.blebooking.backend.booking.BookingCancelled;
import ch.hslu.blebooking.backend.booking.BookingConfirmed;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingResource;
import ch.hslu.blebooking.backend.booking.BookingService;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.booking.CreateBookingRequest;
import ch.hslu.blebooking.backend.booking.OwnedBooking;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.ResourceCatalog;
import ch.hslu.blebooking.backend.resource.ResourceDetails;
import ch.hslu.blebooking.backend.resource.WeeklyWindow;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Creates, lists and cancels bookings (docs/api/booking-api.md §4). Overlaps are handled by {@link BookingWriter}.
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

	BookingServiceImpl(BookingRepository bookingRepository, ResourceCatalog catalog, UserAuthService userAuthService,
			BookingRules rules, BookingWriter writer, BookingMapper mapper, ApplicationEventPublisher events) {
		this.bookingRepository = bookingRepository;
		this.catalog = catalog;
		this.userAuthService = userAuthService;
		this.rules = rules;
		this.writer = writer;
		this.mapper = mapper;
		this.events = events;
	}

	// --- create ---

	@Override
	@Transactional
	public BookingDto create(CreateBookingRequest request, long userId, String role) {
		Instant now = Instant.now();

		// 1. account still ACTIVE (a token stays valid for up to 15 minutes after a deactivation)
		boolean active = userAuthService.findById(userId)
			.map(u -> u.status() == UserStatus.ACTIVE)
			.orElse(false);
		if (!active) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your account is not active.");
		}

		// 2. request on its own: complete, end > start, duration (D7), future and within horizon (D8)
		if (request == null || request.resourceId() == null || request.start() == null || request.end() == null) {
			throw validation("resourceId, start and end are required.");
		}
		Instant start = request.start().toInstant();
		Instant end = request.end().toInstant();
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

		// 3. resource visible to the user (D4)
		ResourceDetails resource = catalog.findVisible(request.resourceId(), role)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Resource not found"));

		// 4. + 5. slot grid of the matching window (D6) and inside one eligible window on one day (D3, D7)
		checkWindow(resource.windows(), start, end, duration);

		// 6. still ACTIVE, and stays so until commit: deactivating the resource waits for this transaction (FR-03.02)
		if (!catalog.lockActive(resource.id())) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Resource not found");
		}

		// 7. no blocking overlap (D10), enforced by the database
		Booking booking = writer.insert(new Booking(userId, resource.id(), start, end,
				BookingWriter.price(resource.pricePerHour(), duration)));

		events.publishEvent(new BookingConfirmed(booking.getId()));
		return mapper.toDto(booking, new BookingResource(resource.id(), resource.name(), resource.type(),
				resource.position()), now);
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
		Instant now = Instant.now();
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
		return mapper.toDtos(List.of(booking), Instant.now()).getFirst();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<OwnedBooking> findById(long bookingId) {
		return bookingRepository.findById(bookingId)
			.map(b -> new OwnedBooking(b.getUserId(), mapper.toDtos(List.of(b), Instant.now()).getFirst()));
	}

	/** Upcoming = not ended yet and still blocking (contract §4, GET /bookings). */
	private static boolean isUpcoming(Booking b, Instant now) {
		return b.getEndTime().isAfter(now) && BookingRules.BLOCKING.contains(b.getStatus());
	}

	// --- cancel ---

	@Override
	@Transactional
	public void cancel(long bookingId, long userId) {
		// the row lock serialises concurrent cancellations, so only one of them publishes an event
		Booking booking = bookingRepository.findForUpdate(bookingId, userId).orElseThrow(BookingServiceImpl::notFound);
		if (booking.getStatus() == BookingStatus.CANCELLED) {
			return; // D12: idempotent, no change and no second event
		}
		if (!mapper.isCancellable(booking, Instant.now())) {
			throw new ApiException(ErrorCode.INVALID_STATUS, "This booking can no longer be cancelled.");
		}
		booking.cancel();
		events.publishEvent(new BookingCancelled(booking.getId()));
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
