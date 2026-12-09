package ch.hslu.blebooking.backend.invoice.internal;

import net.codecrete.qrbill.generator.Bill;

record BillReference(String reference) {
	static BillReference forInvoice(String invoiceNumber) {
		Bill bill = new Bill();
		bill.createAndSetCreditorReference(invoiceNumber.replaceAll("[^A-Za-z0-9]", ""));
		return new BillReference(bill.getReference());
	}
}
