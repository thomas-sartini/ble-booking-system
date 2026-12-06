package ch.hslu.blebooking.backend.notification;

/**
 * Sends emails over the configured provider ({@code app.mail.provider}: SMTP or Brevo). Used by the booking mails
 * and by the account mails (invitation, password reset).
 */
public interface MailService {

	/**
	 * Sends the mail. Never throws: a failure is logged without address or content, written to the audit log as
	 * {@code MAIL_FAILED} (kind and error type only, never the content or a token) and reported by the return value,
	 * so the caller's action is not rolled back.
	 *
	 * @return {@code true} if the mail was handed to the provider, or skipped because {@code app.mail.enabled} is
	 *         {@code false}; {@code false} if the delivery failed
	 */
	boolean send(MailMessage message);

}
