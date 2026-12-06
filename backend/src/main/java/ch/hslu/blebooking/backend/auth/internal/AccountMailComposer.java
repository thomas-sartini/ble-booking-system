package ch.hslu.blebooking.backend.auth.internal;

import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.user.Role;

/**
 * Builds the invitation and password reset mails (English, plain text). The link is the only place where the raw
 * token appears.
 */
final class AccountMailComposer {

	private AccountMailComposer() {
	}

	static MailMessage invitation(String to, Role role, String link, int validHours) {
		return new MailMessage("INVITATION", to, "You are invited to BLE Booking", """
				Hello,

				you have been invited to the BLE Booking System with the role %s.

				Create your account here (the link works once and is valid for %d hours):
				%s

				If you did not expect this invitation, you can ignore this email.

				BLE Booking System
				""".formatted(role, validHours, link));
	}

	static MailMessage passwordReset(String to, String firstName, String link, int validMinutes) {
		return new MailMessage("PASSWORD_RESET", to, "Reset your BLE Booking password", """
				Hello %s,

				we received a request to reset your password.

				Choose a new password here (the link works once and is valid for %d minutes):
				%s

				If you did not ask for this, you can ignore this email: your password stays as it is.

				BLE Booking System
				""".formatted(firstName, validMinutes, link));
	}

}
