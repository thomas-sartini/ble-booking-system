package ch.hslu.blebooking.backend.auth.internal;

import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import ch.hslu.blebooking.backend.notification.MailMessage;
import ch.hslu.blebooking.backend.notification.MailService;

/**
 * Sends invitation and password reset mails after the surrounding transaction committed, on the application task
 * executor. The request therefore never waits for the mail provider (the response time does not show whether an address
 * exists) and a rolled-back transaction sends no dead link.
 * <p>
 * Deliberately no Spring event: Spring Modulith persists the events of every {@code @TransactionalEventListener} in
 * {@code event_publication}, which would store the raw token. Here the message lives only in memory until it is sent.
 * A failure is logged and audited as MAIL_FAILED by the {@link MailService}; there is no retry.
 */
@Component
class AccountMailSender {

	private final MailService mail;
	private final Executor executor;

	AccountMailSender(MailService mail, @Qualifier("applicationTaskExecutor") Executor executor) {
		this.mail = mail;
		this.executor = executor;
	}

	/** Sends after the commit of the current transaction (immediately if there is none). */
	void sendAfterCommit(MailMessage message) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			send(message);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				send(message);
			}
		});
	}

	private void send(MailMessage message) {
		executor.execute(() -> mail.send(message));
	}

}
