package ch.hslu.blebooking.backend.notification.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Mail settings of the application. The SMTP server itself is configured with spring.mail.*.
 *
 * @param enabled  whether emails are sent at all (APP_MAIL_ENABLED, default false)
 * @param from     sender address (APP_MAIL_FROM)
 * @param provider how emails are sent (APP_MAIL_PROVIDER, default smtp)
 * @param brevo    settings of the Brevo provider
 */
@ConfigurationProperties("app.mail")
record MailProperties(boolean enabled, String from, @DefaultValue("smtp") Provider provider,
		@DefaultValue Brevo brevo) {

	enum Provider {
		SMTP, BREVO
	}

	/**
	 * @param apiKey Brevo API key (BREVO_API_KEY), sent as the {@code api-key} header
	 * @param url    endpoint of the transactional email API
	 */
	record Brevo(String apiKey, @DefaultValue("https://api.brevo.com/v3/smtp/email") String url) {

		@Override
		public String toString() {
			return "Brevo[url=" + url + "]";
		}

	}

}
