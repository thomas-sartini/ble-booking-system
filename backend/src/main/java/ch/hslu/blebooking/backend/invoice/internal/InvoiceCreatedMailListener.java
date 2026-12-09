package ch.hslu.blebooking.backend.invoice.internal;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
class InvoiceCreatedMailListener {
	private final InvoiceApplicationService invoices;

	InvoiceCreatedMailListener(InvoiceApplicationService invoices) {
		this.invoices = invoices;
	}

	@ApplicationModuleListener
	void on(InvoiceCreated event) {
		invoices.sendNewInvoiceMail(event.invoiceId());
	}
}
