package ch.hslu.blebooking.backend.invoice.internal;

import ch.hslu.blebooking.backend.invoice.InvoiceStatus;

record InvoiceStatusChanged(long invoiceId, InvoiceStatus status) {
}
