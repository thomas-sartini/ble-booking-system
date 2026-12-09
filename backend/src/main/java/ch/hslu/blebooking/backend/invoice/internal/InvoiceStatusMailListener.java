package ch.hslu.blebooking.backend.invoice.internal;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
class InvoiceStatusMailListener {
	private final InvoiceApplicationService invoices;

	InvoiceStatusMailListener(InvoiceApplicationService invoices) {
		this.invoices = invoices;
	}

	@ApplicationModuleListener
	void on(InvoiceStatusChanged event) {
		invoices.sendStatusMail(event.invoiceId(), event.status());
	}
}
