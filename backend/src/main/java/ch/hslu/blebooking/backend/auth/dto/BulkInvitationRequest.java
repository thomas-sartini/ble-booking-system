package ch.hslu.blebooking.backend.auth.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Several invitations at once, e.g. from a CSV file. The rows are checked one by one by the service, so a row with a
 * wrong address does not stop the others; only the size of the list is checked here.
 *
 * @param invitations 1 to {@value #MAX_ROWS} rows
 */
public record BulkInvitationRequest(
	@NotNull @Size(min = 1, max = MAX_ROWS) List<@NotNull Row> invitations
) {

	/** Upper limit per request: every row sends a mail, and the admin should be able to check the answer. */
	public static final int MAX_ROWS = 200;

	/** Email and role as typed; the role is {@code STUDENT}, {@code STAFF} or {@code ADMIN}, in any case. */
	public record Row(String email, String role) {
	}

}
