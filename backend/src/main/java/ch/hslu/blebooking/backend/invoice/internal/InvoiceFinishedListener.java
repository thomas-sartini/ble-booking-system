package ch.hslu.blebooking.backend.invoice.internal;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import ch.hslu.blebooking.backend.booking.BookingFinished;
import ch.hslu.blebooking.backend.booking.BookingStatus;

@Component
class InvoiceFinishedListener {
	private final InvoiceApplicationService invoices;

	InvoiceFinishedListener(InvoiceApplicationService invoices) {
		this.invoices = invoices;
	}

	@ApplicationModuleListener
	void on(BookingFinished event) {
		if (event.status() == BookingStatus.COMPLETED || event.status() == BookingStatus.NO_SHOW) {
			invoices.create(event);
		}
	}
}
