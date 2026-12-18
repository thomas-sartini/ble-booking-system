package ch.hslu.blebooking.backend.booking.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.booking.BookingConfirmed;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingResource;
import ch.hslu.blebooking.backend.booking.WalkIn;
import ch.hslu.blebooking.backend.booking.WalkInOptions;
import ch.hslu.blebooking.backend.booking.WalkInRequest;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.ResourceCatalog;
import ch.hslu.blebooking.backend.resource.ResourceDetails;
import ch.hslu.blebooking.backend.resource.WeeklyWindow;
import ch.hslu.blebooking.backend.user.UserAuthService;
import ch.hslu.blebooking.backend.user.UserStatus;

/**
 * Walk-in (FR-03.05): a booking from now. Same rules as POST /bookings for account, role, window and overlap, but
 * without the slot grid and the "start in the future" rule, which a start of "now" cannot meet. The start is in the
 * past by less than a minute, so the ticket window (start − 10 min … end − 10 min, ble-protocol.md §12.2) is open
 * right away.
 */
@Service
class WalkInService implements WalkIn {

	private final BookingRepository bookingRepository;
	private final ResourceCatalog catalog;
	private final UserAuthService userAuthService;
	private final BookingRules rules;
	private final BookingWriter writer;
	private final BookingMapper mapper;
	private final ApplicationEventPublisher events;
	private final AuditTrail audit;
	private final Clock clock;

	WalkInService(BookingRepository bookingRepository, ResourceCatalog catalog, UserAuthService userAuthService,
			BookingRules rules, BookingWriter writer, BookingMapper mapper, ApplicationEventPublisher events,
			AuditTrail audit, Clock clock) {
		this.bookingRepository = bookingRepository;
		this.catalog = catalog;
		this.userAuthService = userAuthService;
		this.rules = rules;
		this.writer = writer;
		this.mapper = mapper;
		this.events = events;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional
	public BookingDto create(long resourceId, WalkInRequest request, long userId, String role) {
		Instant now = clock.instant();

		// 1. account still ACTIVE (a token stays valid for up to 15 minutes after a deactivation)
		boolean active = userAuthService.findById(userId)
			.map(u -> u.status() == UserStatus.ACTIVE)
			.orElse(false);
		if (!active) {
			throw new ApiException(ErrorCode.FORBIDDEN, "Your account is not active.");
		}

		// 2. duration
		Integer minutes = request == null ? null : request.durationMinutes();
		if (minutes == null || !DURATIONS.contains(minutes)) {
			throw new ApiException(ErrorCode.VALIDATION_ERROR, "durationMinutes must be one of " + DURATIONS + ".");
		}

		// 3. resource visible to the user (D4)
		ResourceDetails resource = visible(resourceId, role);

		// 4. inside one eligible window that contains now, until the end (D3, D7)
		Instant start = start(now);
		Duration duration = Duration.ofMinutes(minutes);
		Instant end = start.plus(duration);
		Instant windowEnd = windowEnd(resource.windows(), start).orElseThrow(WalkInService::outsideAvailability);
		if (end.isAfter(windowEnd)) {
			throw outsideAvailability();
		}

		// 5. still ACTIVE, and stays so until commit: deactivating the resource waits for this transaction (FR-03.02)
		if (!catalog.lockActive(resource.id())) {
			throw new ApiException(ErrorCode.NOT_FOUND, "Resource not found");
		}

		// 6. no blocking overlap (D10), enforced by the database
		Booking booking = writer.insert(new Booking(userId, resource.id(), start, end,
				BookingWriter.price(resource.pricePerHour(), duration)));

		audit.record(BookingWriter.created(booking, userId, true));
		events.publishEvent(new BookingConfirmed(booking.getId()));
		return mapper.toDto(booking, new BookingResource(resource.id(), resource.name(), resource.type(),
				resource.position()), now);
	}

	@Override
	@Transactional(readOnly = true)
	public WalkInOptions options(long resourceId, long userId, String role) {
		ResourceDetails resource = visible(resourceId, role);
		Instant start = start(clock.instant());
		Optional<Instant> windowEnd = windowEnd(resource.windows(), start);
		if (windowEnd.isEmpty()) {
			return new WalkInOptions(mapper.local(start), null, List.of());
		}
		List<Booking> blocking = bookingRepository.findByResourceIdAndStatusInAndStartTimeBeforeAndEndTimeAfter(
				resource.id(), BookingRules.BLOCKING, windowEnd.get(), start);
		if (blocking.stream().anyMatch(b -> !b.getStartTime().isAfter(start))) {
			return new WalkInOptions(mapper.local(start), null, List.of()); // in use or booked right now
		}
		Instant freeUntil = blocking.stream()
			.map(Booking::getStartTime)
			.min(Comparator.naturalOrder())
			.filter(next -> next.isBefore(windowEnd.get()))
			.orElse(windowEnd.get());
		List<Integer> durations = DURATIONS.stream()
			.filter(m -> !start.plus(Duration.ofMinutes(m)).isAfter(freeUntil))
			.toList();
		return new WalkInOptions(mapper.local(start), mapper.local(freeUntil), durations);
	}

	private ResourceDetails visible(long resourceId, String role) {
		return catalog.findVisible(resourceId, role)
			.orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Resource not found"));
	}

	/** Now, rounded down to the minute. */
	private static Instant start(Instant now) {
		return now.truncatedTo(ChronoUnit.MINUTES);
	}

	/**
	 * The latest end of the eligible windows on the start's weekday that contain the start; empty if there is none.
	 * Windows are not joined, the same as for POST /bookings.
	 */
	private Optional<Instant> windowEnd(List<WeeklyWindow> windows, Instant start) {
		ZonedDateTime local = start.atZone(rules.zone());
		LocalDate date = local.toLocalDate();
		LocalTime time = local.toLocalTime();
		return windows.stream()
			.filter(w -> w.dayOfWeek() == date.getDayOfWeek())
			.filter(w -> !time.isBefore(w.start()) && time.isBefore(w.end()))
			.map(w -> ZonedDateTime.of(date, w.end(), rules.zone()).toInstant())
			.max(Comparator.naturalOrder());
	}

	private static ApiException outsideAvailability() {
		return new ApiException(ErrorCode.OUTSIDE_AVAILABILITY, "This time is not bookable for you.");
	}

}
