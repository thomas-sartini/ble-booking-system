package ch.hslu.blebooking.backend.user;

import ch.hslu.blebooking.backend.common.paging.PageResult;

/**
 * Account management for admins (FR-01.03). The controller enforces the ADMIN role.
 */
public interface UserAdministration {

	/**
	 * Matching users, sorted by last name, first name and id. {@code VALIDATION_ERROR} for an invalid page or size.
	 */
	PageResult<AdminUserDto> search(AdminUserFilter filter, int page, int size);

	/**
	 * Changes a user. {@code NOT_FOUND} for an unknown id, {@code VALIDATION_ERROR} for invalid names or a status of
	 * {@code INVITED}, {@code SELF_CHANGE_FORBIDDEN} if the admin deactivates or demotes themselves and
	 * {@code LAST_ADMIN} if no other active admin would remain. Deactivating also fires {@link UserDeactivated}.
	 */
	AdminUserDto update(long actorId, long userId, UpdateUserRequest request);

}
