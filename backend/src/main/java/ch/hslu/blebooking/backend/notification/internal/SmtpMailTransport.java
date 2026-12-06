package ch.hslu.blebooking.backend.notification.internal;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.notification.MailMessage;

/**
 * Provider {@code smtp}: Spring's {@link JavaMailSender} with spring.mail.* (Mailpit locally).
 */
@Component
class SmtpMailTransport implements MailTransport {

	private final ObjectProvider<JavaMailSender> mailSender;
	private final String mailHost;

	SmtpMailTransport(ObjectProvider<JavaMailSender> mailSender, @Value("${spring.mail.host:}") String mailHost) {
		this.mailSender = mailSender;
		this.mailHost = mailHost;
	}

	@Override
	public void send(MailMessage message, String from) {
		JavaMailSender sender = mailSender.getIfAvailable();
		if (sender == null || mailHost.isBlank()) {
			throw new IllegalStateException("no mail server configured (SPRING_MAIL_HOST)");
		}
		SimpleMailMessage mail = new SimpleMailMessage();
		mail.setFrom(from);
		mail.setTo(message.to());
		mail.setSubject(message.subject());
		mail.setText(message.body());
		sender.send(mail);
	}

}
