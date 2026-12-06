package ch.hslu.blebooking.backend.resource.internal;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

import ch.hslu.blebooking.backend.resource.ResourceType;

/** A {@link ch.hslu.blebooking.backend.resource.ResourceRequest} after validation: trimmed, parsed, price with 2 decimals. */
record ValidResource(String name, String description, ResourceType type, String position, BigDecimal pricePerHour,
		List<Window> windows) {

	record Window(DayOfWeek dayOfWeek, LocalTime start, LocalTime end, String permittedRole) {
	}

}
