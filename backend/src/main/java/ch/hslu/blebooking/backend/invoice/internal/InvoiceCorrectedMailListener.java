package ch.hslu.blebooking.backend.invoice.internal;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
class InvoiceCorrectedMailListener {
	private final InvoiceApplicationService invoices;

	InvoiceCorrectedMailListener(InvoiceApplicationService invoices) {
		this.invoices = invoices;
	}

	@ApplicationModuleListener
	void on(InvoiceCorrected event) {
		invoices.sendCorrectedMail(event.invoiceId());
	}
}
