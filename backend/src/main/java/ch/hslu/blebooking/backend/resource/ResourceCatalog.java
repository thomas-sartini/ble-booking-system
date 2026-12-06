package ch.hslu.blebooking.backend.resource;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Public API of the resource catalog.
 * <p>
 * The role is the JWT "role" claim as a string ({@code STUDENT}, {@code STAFF}, {@code ADMIN}), because this
 * module does not depend on the user module. A window is eligible if its permitted role equals the role;
 * {@code ADMIN} is eligible for every window (D3). A resource is visible if it is ACTIVE and has at least one
 * eligible window (D4).
 */
public interface ResourceCatalog {

	/**
	 * Visible resources, sorted by name.
	 * @param role the user's role
	 * @param type optional type filter, {@code null} for all
	 * @param q optional case-insensitive search in name, description and position, {@code null} or blank for all
	 */
	List<ResourceSummary> findVisible(String role, ResourceType type, String q);

	/**
	 * A visible resource with its eligible windows, or empty if it is unknown, inactive or not visible.
	 */
	Optional<ResourceDetails> findVisible(long id, String role);

	/**
	 * Locks the resource row against a status change until the end of the caller's transaction ({@code FOR SHARE}) and
	 * tells whether the resource is ACTIVE. A booking must call this in its own transaction before it inserts, so it
	 * and the deactivation of the resource (which locks the row exclusively and cancels the future bookings,
	 * FR-03.02) run one after the other: the new booking is either already there when the resource is deactivated
	 * and gets cancelled, or it sees INACTIVE here and is refused. Several bookings share the lock and do not wait for
	 * each other. The status is read after the lock was granted, never from a cache.
	 * @return {@code false} if the resource is unknown or not ACTIVE
	 * @throws org.springframework.transaction.IllegalTransactionStateException outside a transaction
	 */
	boolean lockActive(long resourceId);

	/**
	 * Resources by id, in any status and without visibility rules. Only for showing data the user already
	 * owns, e.g. the resource of an existing booking after the resource became INACTIVE. Unknown ids are skipped.
	 */
	List<ResourceSummary> findByIds(Collection<Long> ids);

}
