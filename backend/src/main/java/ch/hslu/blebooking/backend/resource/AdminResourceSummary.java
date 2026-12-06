package ch.hslu.blebooking.backend.resource;

/**
 * Resource in the admin list (FR-03.01), in any status. The price is a string with 2 decimals, e.g. "12.50".
 *
 * @param terminal the current terminal (ACTIVE or INACTIVE), {@code null} if the resource has none
 */
public record AdminResourceSummary(long id, String name, String description, ResourceType type, String position,
		String pricePerHour, ResourceStatus status, AdminResourceTerminal terminal) {
}
