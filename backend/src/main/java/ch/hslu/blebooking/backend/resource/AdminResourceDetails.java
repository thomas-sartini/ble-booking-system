package ch.hslu.blebooking.backend.resource;

import java.util.List;

/**
 * A resource with all fields and all windows of all roles (admin view), sorted by day, start and role.
 */
public record AdminResourceDetails(long id, String name, String description, ResourceType type, String position,
		String pricePerHour, ResourceStatus status, String timeZone, AdminResourceTerminal terminal,
		List<AdminWindow> windows) {
}
