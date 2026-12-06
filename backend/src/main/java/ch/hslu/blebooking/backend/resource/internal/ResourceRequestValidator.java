package ch.hslu.blebooking.backend.resource.internal;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.common.config.BookingProperties;
import ch.hslu.blebooking.backend.common.error.ApiException;
import ch.hslu.blebooking.backend.common.error.ErrorCode;
import ch.hslu.blebooking.backend.resource.ResourceRequest;
import ch.hslu.blebooking.backend.resource.ResourceRequest.WindowRequest;
import ch.hslu.blebooking.backend.resource.ResourceType;

/**
 * Validates POST and PUT /admin/resources. The first problem is reported as {@code VALIDATION_ERROR} with a detail
 * that names the field (and the window, 1-based) so an admin can fix it.
 * <p>
 * Windows: start before end, both on the booking slot grid (a multiple of the slot size since midnight, so the
 * slots that {@code BookingRules} derives from the window start fit the window exactly), only roles that users can
 * book as (STUDENT, STAFF; ADMIN may book in every window anyway), and no overlap of two windows for the same role on
 * the same day. Adjacent windows (end = next start) are fine; windows of different roles may overlap.
 */
@Component
class ResourceRequestValidator {

	static final int NAME_MAX = 100;
	static final int TEXT_MAX = 255;
	/** DECIMAL(10,2) */
	private static final BigDecimal PRICE_MAX = new BigDecimal("99999999.99");
	private static final Set<String> ROLES = Set.of("STUDENT", "STAFF");
	private static final Pattern TIME = Pattern.compile("\\d{2}:\\d{2}");

	private final BookingProperties properties;

	ResourceRequestValidator(BookingProperties properties) {
		this.properties = properties;
	}

	ValidResource validate(ResourceRequest request) {
		if (request == null) {
			throw invalid("A request body is required.");
		}
		String name = request.name() == null ? "" : request.name().strip();
		if (name.isEmpty() || name.length() > NAME_MAX) {
			throw invalid("name must be between 1 and " + NAME_MAX + " characters.");
		}
		String description = optionalText("description", request.description());
		String position = optionalText("position", request.position());
		ResourceType type = parseType(request.type());
		BigDecimal price = price(request.pricePerHour());
		List<ValidResource.Window> windows = windows(request.windows());
		return new ValidResource(name, description, type, position, price, windows);
	}

	private static String optionalText(String field, String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String text = value.strip();
		if (text.length() > TEXT_MAX) {
			throw invalid(field + " must be at most " + TEXT_MAX + " characters.");
		}
		return text;
	}

	private static ResourceType parseType(String type) {
		for (ResourceType candidate : ResourceType.values()) {
			if (candidate.name().equals(type)) {
				return candidate;
			}
		}
		throw invalid("type must be MOBILE or FIXED.");
	}

	private static BigDecimal price(BigDecimal price) {
		if (price == null) {
			throw invalid("pricePerHour is required.");
		}
		if (price.signum() < 0) {
			throw invalid("pricePerHour must not be negative.");
		}
		if (price.stripTrailingZeros().scale() > 2) {
			throw invalid("pricePerHour must have at most 2 decimals.");
		}
		if (price.compareTo(PRICE_MAX) > 0) {
			throw invalid("pricePerHour must not be more than " + PRICE_MAX.toPlainString() + ".");
		}
		return price.setScale(2);
	}

	private List<ValidResource.Window> windows(List<WindowRequest> requests) {
		if (requests == null) {
			throw invalid("windows is required, use an empty list for none.");
		}
		List<ValidResource.Window> windows = new ArrayList<>();
		for (int i = 0; i < requests.size(); i++) {
			windows.add(window(i + 1, requests.get(i)));
		}
		checkOverlaps(windows);
		return windows.stream()
			.sorted(Comparator.comparing(ValidResource.Window::dayOfWeek)
				.thenComparing(ValidResource.Window::start)
				.thenComparing(ValidResource.Window::permittedRole))
			.toList();
	}

	private ValidResource.Window window(int number, WindowRequest w) {
		String label = "Window " + number + ": ";
		if (w == null) {
			throw invalid(label + "is empty.");
		}
		DayOfWeek day = parseDay(label, w.dayOfWeek());
		LocalTime start = parseTime(label, "start", w.start());
		LocalTime end = parseTime(label, "end", w.end());
		if (!start.isBefore(end)) {
			throw invalid(label + "start must be before end.");
		}
		int slot = properties.slotMinutes();
		if (minutes(start) % slot != 0 || minutes(end) % slot != 0) {
			throw invalid(label + "start and end must lie on the " + slot + "-minute slot grid.");
		}
		if (w.permittedRole() == null || !ROLES.contains(w.permittedRole())) {
			throw invalid(label + "permittedRole must be STUDENT or STAFF.");
		}
		return new ValidResource.Window(day, start, end, w.permittedRole());
	}

	private static int minutes(LocalTime time) {
		return time.getHour() * 60 + time.getMinute();
	}

	private static DayOfWeek parseDay(String label, String day) {
		if (day != null) {
			for (DayOfWeek candidate : DayOfWeek.values()) {
				if (candidate.name().equals(day)) {
					return candidate;
				}
			}
		}
		throw invalid(label + "dayOfWeek must be MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY or SUNDAY.");
	}

	private static LocalTime parseTime(String label, String field, String value) {
		if (value != null && TIME.matcher(value).matches()) {
			try {
				return LocalTime.parse(value);
			}
			catch (DateTimeParseException e) {
				// falls through to the message below
			}
		}
		throw invalid(label + field + " must be a time like 08:00 (HH:mm).");
	}

	private static void checkOverlaps(List<ValidResource.Window> windows) {
		for (int i = 0; i < windows.size(); i++) {
			for (int j = i + 1; j < windows.size(); j++) {
				ValidResource.Window a = windows.get(i);
				ValidResource.Window b = windows.get(j);
				if (a.dayOfWeek() == b.dayOfWeek() && a.permittedRole().equals(b.permittedRole())
						&& a.start().isBefore(b.end()) && b.start().isBefore(a.end())) {
					throw invalid("Windows " + (i + 1) + " and " + (j + 1) + " overlap on "
							+ a.dayOfWeek().name().toLowerCase(Locale.ROOT) + " for " + a.permittedRole() + ".");
				}
			}
		}
	}

	private static ApiException invalid(String detail) {
		return new ApiException(ErrorCode.VALIDATION_ERROR, detail);
	}

}
