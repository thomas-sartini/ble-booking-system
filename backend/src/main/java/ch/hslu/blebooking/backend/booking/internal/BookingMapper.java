package ch.hslu.blebooking.backend.booking.internal;

import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.booking.BookingResource;
import ch.hslu.blebooking.backend.booking.BookingStatus;
import ch.hslu.blebooking.backend.resource.ResourceCatalog;
import ch.hslu.blebooking.backend.resource.ResourceSummary;

/**
 * Turns booking rows into the API shape (contract §3), shared by the user, walk-in and admin endpoints.
 */
@Component
class BookingMapper {

	static final String CURRENCY = "CHF";

	private final ResourceCatalog catalog;
	private final BookingRules rules;

	BookingMapper(ResourceCatalog catalog, BookingRules rules) {
		this.catalog = catalog;
		this.rules = rules;
	}

	List<BookingDto> toDtos(List<Booking> bookings, Instant now) {
		Map<Long, BookingResource> resources = resources(bookings);
		return bookings.stream().map(b -> toDto(b, resources.get(b.getResourceId()), now)).toList();
	}

	/** The resources of the bookings by id, looked up in one call, in any status. */
	Map<Long, BookingResource> resources(Collection<Booking> bookings) {
		Map<Long, ResourceSummary> found = catalog
			.findByIds(bookings.stream().map(Booking::getResourceId).distinct().toList()).stream()
			.collect(Collectors.toMap(ResourceSummary::id, Function.identity()));
		return bookings.stream().map(Booking::getResourceId).distinct()
			.collect(Collectors.toMap(Function.identity(), id -> {
				ResourceSummary r = found.get(id);
				// cannot be missing: deleting a resource deletes its bookings (ON DELETE CASCADE)
				return r == null ? new BookingResource(id, null, null, null)
						: new BookingResource(r.id(), r.name(), r.type(), r.position());
			}));
	}

	BookingDto toDto(Booking b, BookingResource resource, Instant now) {
		return new BookingDto(b.getId(), resource, local(b.getStartTime()), local(b.getEndTime()), b.getStatus(),
				price(b), CURRENCY, isCancellable(b, now), local(b.getCreatedAt()), local(b.getActualStart()),
				local(b.getActualEnd()), b.getEndReason());
	}

	/** D12: status BOOKED and the start has not been reached. */
	boolean isCancellable(Booking b, Instant now) {
		return b.getStatus() == BookingStatus.BOOKED && !rules.isPast(b.getStartTime(), now);
	}

	static String price(Booking b) {
		return b.getLockedPrice().setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	/** In the booking zone; {@code null} stays {@code null}. */
	OffsetDateTime local(Instant instant) {
		return instant == null ? null : instant.atZone(rules.zone()).toOffsetDateTime();
	}

}
