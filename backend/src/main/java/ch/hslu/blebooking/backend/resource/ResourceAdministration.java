package ch.hslu.blebooking.backend.resource;

import ch.hslu.blebooking.backend.common.paging.PageResult;

/**
 * Resource administration (FR-03.01, FR-03.02). Only for admins; the controller enforces the role. Errors are thrown
 * as {@link ch.hslu.blebooking.backend.common.error.ApiException}. Resources are never deleted: their bookings
 * would be deleted with them (ON DELETE CASCADE), so a resource is taken out of service with INACTIVE instead.
 */
public interface ResourceAdministration {

	/**
	 * Resources in any status, sorted by name. {@code VALIDATION_ERROR} for an invalid page or size.
	 * @param status optional status filter, {@code null} for all
	 * @param q      optional case-insensitive search in the name, {@code null} or blank for all
	 */
	PageResult<AdminResourceSummary> search(ResourceStatus status, String q, int page, int size);

	/** {@code NOT_FOUND} for an unknown id. */
	AdminResourceDetails get(long id);

	/**
	 * Creates an ACTIVE resource with its windows. {@code VALIDATION_ERROR} with a clear detail for an invalid request.
	 * @param adminUserId the admin, for the audit log
	 */
	AdminResourceDetails create(long adminUserId, ResourceRequest request);

	/**
	 * Replaces all fields and all windows. Existing bookings keep their price; the new price only applies to new
	 * bookings. {@code VALIDATION_ERROR} for an invalid request, {@code NOT_FOUND} for an unknown id.
	 */
	AdminResourceDetails update(long adminUserId, long id, ResourceRequest request);

	/**
	 * Sets ACTIVE or INACTIVE. INACTIVE publishes {@link ResourceDeactivated}, which cancels the future BOOKED
	 * bookings; the same status again is no change. {@code VALIDATION_ERROR} for another status, {@code NOT_FOUND}
	 * for an unknown id.
	 */
	ResourceStatusResult updateStatus(long adminUserId, long id, UpdateResourceStatusRequest request);

}
