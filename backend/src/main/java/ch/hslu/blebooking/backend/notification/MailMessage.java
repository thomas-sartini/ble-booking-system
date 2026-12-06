package ch.hslu.blebooking.backend.notification;

import java.util.Objects;

/**
 * A plain-text email. The body can contain links with tokens, so {@link #toString()} shows only the kind and the
 * message never ends up in a log by accident.
 *
 * @param kind    what the mail is for, e.g. {@code INVITATION}; goes into logs and the audit log (max 30 chars)
 * @param to      recipient address
 * @param subject subject line
 * @param body    plain text
 */
public record MailMessage(String kind, String to, String subject, String body) {

	public MailMessage {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(to, "to");
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(body, "body");
	}

	@Override
	public String toString() {
		return "MailMessage[kind=" + kind + "]";
	}

}
