package ch.hslu.blebooking.backend.invoice;

import jakarta.validation.constraints.NotNull;

public record ChangeInvoiceStatusRequest(@NotNull InvoiceStatus status) {
}
