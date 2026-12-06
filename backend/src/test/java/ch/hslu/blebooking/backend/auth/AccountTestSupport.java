package ch.hslu.blebooking.backend.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.mockito.ArgumentCaptor;

import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;

/**
 * Helpers for the account ITs that replace the mail service with a mock.
 */
final class AccountTestSupport {

	private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

	private AccountTestSupport() {
	}

	/** The mock reports success unless a test says otherwise. */
	static void mailSucceeds(MailService mail) {
		when(mail.send(any())).thenReturn(true);
	}

	/** Mails are sent asynchronously after the commit: waits (up to 5 s) until exactly {@code count} were sent. */
	static List<MailMessage> sent(MailService mail, int count) {
		ArgumentCaptor<MailMessage> captor = ArgumentCaptor.forClass(MailMessage.class);
		verify(mail, timeout(5000).times(count)).send(captor.capture());
		return captor.getAllValues();
	}

	static MailMessage sentOnce(MailService mail) {
		return sent(mail, 1).getFirst();
	}

	/** Waits a moment, then checks that no mail was sent. */
	static void noMail(MailService mail) {
		verify(mail, after(500).never()).send(any());
	}

	/** The token in the link of a mail body. */
	static String tokenOf(MailMessage message) {
		Matcher m = TOKEN.matcher(message.body());
		if (!m.find()) {
			throw new AssertionError("no token link in the mail body");
		}
		return m.group(1);
	}

}
