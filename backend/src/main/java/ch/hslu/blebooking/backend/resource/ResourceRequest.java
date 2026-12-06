package ch.hslu.blebooking.backend.resource;

import java.math.BigDecimal;
import java.util.List;

/**
 * Body of POST and PUT /admin/resources. Enums and times are strings, so a wrong value is answered with a clear
 * {@code VALIDATION_ERROR} instead of a generic parse error.
 *
 * @param type         {@code MOBILE} or {@code FIXED}
 * @param pricePerHour at least 0, at most 2 decimals
 * @param windows      the complete list of windows; a PUT replaces all existing windows
 */
public record ResourceRequest(String name, String description, String type, String position, BigDecimal pricePerHour,
		List<WindowRequest> windows) {

	/**
	 * @param dayOfWeek     {@code MONDAY} ... {@code SUNDAY}
	 * @param start         "HH:mm"
	 * @param end           "HH:mm"
	 * @param permittedRole {@code STUDENT} or {@code STAFF}
	 */
	public record WindowRequest(String dayOfWeek, String start, String end, String permittedRole) {
	}

}
