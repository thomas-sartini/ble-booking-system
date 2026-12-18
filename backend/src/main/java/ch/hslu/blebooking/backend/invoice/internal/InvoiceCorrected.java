package ch.hslu.blebooking.backend.invoice.internal;

/** An existing invoice got a new amount after its booking finished again (late check-in). */
record InvoiceCorrected(long invoiceId) {
}
