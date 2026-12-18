package ch.hslu.blebooking.backend.invoice.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.json.JsonMapper;
import ch.hslu.blebooking.backend.booking.BookingDto;
import ch.hslu.blebooking.backend.invoice.InvoiceDto;
import ch.hslu.blebooking.backend.user.UserDto;

final class InvoiceMapper {
	private InvoiceMapper() {
	}

	static InvoiceDto toDto(Invoice invoice, BookingDto booking, UserDto user, JsonMapper json) {
		Calculation calculation = json.readValue(invoice.getCalculationJson(), Calculation.class);
		List<InvoiceDto.InvoicePositionDto> positions = calculation.positions().stream()
				.map(InvoiceMapper::toPositionDto).toList();
		String resourceName = booking == null || booking.resource() == null ? "Resource" : booking.resource().name();
		return new InvoiceDto(invoice.getId(), invoice.getInvoiceNumber(), invoice.getBookingId(), invoice.getUserId(),
				money(invoice.getFinalPrice()), invoice.getStatus(), invoice.getCreatedAt(), invoice.getDueDate(),
				invoice.getPaidAt(), invoice.getQrReference(), positions, resourceName,
				booking == null ? null : booking.start().toInstant(), booking == null ? null : booking.end().toInstant(),
				booking == null || booking.actualStart() == null ? null : booking.actualStart().toInstant(),
				booking == null || booking.actualEnd() == null ? null : booking.actualEnd().toInstant(),
				booking == null || booking.endReason() == null ? null : booking.endReason().name(),
				user == null ? null : displayName(user), user == null ? null : user.email());
	}

	private static InvoiceDto.InvoicePositionDto toPositionDto(InvoicePricing.Position position) {
		// label from the kind, so invoices stored with the former German labels are shown in English too
		return new InvoiceDto.InvoicePositionDto(position.kind().name(), position.kind().label(), position.quantityMinutes(),
				position.rate() == null ? null : money(position.rate()), money(position.amount()));
	}

	private static String displayName(UserDto user) {
		return (user.firstName() + " " + user.lastName()).trim();
	}

	private static String money(BigDecimal amount) {
		return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	private record Calculation(List<InvoicePricing.Position> positions) {
	}
}
