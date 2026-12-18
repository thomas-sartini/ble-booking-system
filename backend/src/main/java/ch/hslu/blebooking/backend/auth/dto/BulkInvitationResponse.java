package ch.hslu.blebooking.backend.auth.dto;

import java.util.List;

import ch.hslu.blebooking.backend.user.Role;

/**
 * Outcome of a bulk invitation, one row per requested row, in the order of the request.
 *
 * @param created number of rows with status {@code CREATED}
 * @param failed  number of all other rows
 */
public record BulkInvitationResponse(int created, int failed, List<Row> rows) {

	/** What happened to a row. Only {@code CREATED} sends a mail. */
	public enum Status {
		CREATED,
		/** The address is already registered. */
		USER_EXISTS,
		/** The same address is in an earlier row of the request. */
		DUPLICATE,
		/** The address or the role is not valid. */
		INVALID
	}

	/**
	 * @param position 1-based position of the row in the request
	 * @param email    the address, trimmed and in lower case (as stored); empty if the row had none
	 * @param role     the role, {@code null} if the row had no valid role
	 * @param message  why the row failed, {@code null} for {@code CREATED}
	 */
	public record Row(int position, String email, Role role, Status status, String message) {
	}

}
