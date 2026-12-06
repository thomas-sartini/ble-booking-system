package ch.hslu.blebooking.backend.notification.internal;

import ch.hslu.blebooking.backend.notification.MailMessage;

/**
 * Delivers one mail over one provider. Throws a {@link RuntimeException} if the delivery fails; its message must not
 * contain the recipient or the content.
 */
interface MailTransport {

	void send(MailMessage message, String from);

	/** The provider's HTTP status if it answered with an error, or {@code null}. */
	class MailTransportException extends RuntimeException {

		private final Integer httpStatus;

		MailTransportException(String message, Integer httpStatus) {
			super(message);
			this.httpStatus = httpStatus;
		}

		Integer httpStatus() {
			return httpStatus;
		}

	}

}
