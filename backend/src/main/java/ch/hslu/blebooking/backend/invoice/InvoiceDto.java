package ch.hslu.blebooking.backend.invoice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record InvoiceDto(long id, String invoiceNumber, long bookingId, long userId, String finalPrice,
		String status, Instant createdAt, LocalDate dueDate, Instant paidAt, String qrReference,
		List<InvoicePositionDto> positions, String resourceName, Instant bookedStart, Instant bookedEnd,
		Instant actualStart, Instant actualEnd, String endReason, String userName, String userEmail) {
	public record InvoicePositionDto(String kind, String label, Long quantityMinutes, String rate, String amount) {
	}
}
