package ch.hslu.blebooking.backend.notification.internal;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import ch.hslu.blebooking.backend.audit.AuditEntry;
import ch.hslu.blebooking.backend.audit.AuditOutcome;
import ch.hslu.blebooking.backend.audit.AuditTrail;
import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;
import ch.hslu.blebooking.backend.notification.internal.MailTransport.MailTransportException;

/**
 * Sends a mail over the configured provider and turns every failure into a log line and a {@code MAIL_FAILED} audit
 * entry. Logs and audit entries contain the kind, provider and error type (and the HTTP status of the provider), never
 * the recipient, the content or a token.
 */
@Service
class MailDispatcher implements MailService {

	private static final Logger log = LoggerFactory.getLogger(MailDispatcher.class);

	private final MailProperties properties;
	private final SmtpMailTransport smtp;
	private final BrevoMailTransport brevo;
	private final AuditTrail audit;
	private final TransactionTemplate newTransaction;

	MailDispatcher(MailProperties properties, SmtpMailTransport smtp, BrevoMailTransport brevo, AuditTrail audit,
			PlatformTransactionManager transactionManager) {
		this.properties = properties;
		this.smtp = smtp;
		this.brevo = brevo;
		this.audit = audit;
		this.newTransaction = new TransactionTemplate(transactionManager);
		// The failure must be recorded even if the caller's transaction (e.g. a retried booking mail) rolls back.
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Override
	public boolean send(MailMessage message) {
		if (!properties.enabled()) {
			log.info("mail disabled, skipped {} mail", message.kind());
			return true;
		}
		MailProperties.Provider provider = properties.provider();
		try {
			(provider == MailProperties.Provider.BREVO ? brevo : smtp).send(message, properties.from());
			log.info("Sent {} mail via {}", message.kind(), provider);
			return true;
		}
		catch (RuntimeException e) {
			Integer status = e instanceof MailTransportException m ? m.httpStatus() : null;
			log.error("Could not send {} mail via {} ({}{})", message.kind(), provider, e.getClass().getSimpleName(),
					status == null ? "" : ", HTTP " + status);
			recordFailure(message.kind(), provider, e, status);
			return false;
		}
	}

	private void recordFailure(String kind, MailProperties.Provider provider, RuntimeException error, Integer status) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("kind", kind);
		details.put("provider", provider.name().toLowerCase());
		details.put("error", error.getClass().getSimpleName());
		if (status != null) {
			details.put("httpStatus", status);
		}
		try {
			newTransaction.executeWithoutResult(tx -> audit
				.record(new AuditEntry(null, "MAIL_FAILED", "MAIL", null, AuditOutcome.FAILURE, details)));
		}
		catch (RuntimeException e) {
			log.error("Could not write the MAIL_FAILED audit entry ({})", e.getClass().getSimpleName());
		}
	}

}
