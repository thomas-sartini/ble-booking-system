package ch.hslu.blebooking.backend.invoice.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import ch.hslu.blebooking.backend.booking.BookingEndReason;

/** Deterministic billing rules; amounts and rounding positions have one source. */
public final class InvoicePricing {
	private static final BigDecimal OVERAGE_FACTOR = new BigDecimal("1.5");
	private static final BigDecimal NO_SHOW_FACTOR = new BigDecimal("0.5");
	private static final BigDecimal MISSING_FEE = new BigDecimal("50.00");
	private static final BigDecimal CASH_UNIT = new BigDecimal("0.05");

	private InvoicePricing() {
	}

	public static Breakdown calculate(BigDecimal lockedPrice, Instant bookedStart, Instant bookedEnd,
			Instant actualStart, Instant actualEnd, BookingEndReason endReason, boolean noShow) {
		long bookedMinutes = Duration.between(bookedStart, bookedEnd).toMinutes();
		if (bookedMinutes <= 0) {
			throw new IllegalArgumentException("Booking duration must be positive");
		}
		BigDecimal hourlyPrice = lockedPrice.multiply(BigDecimal.valueOf(60))
				.divide(BigDecimal.valueOf(bookedMinutes), 8, RoundingMode.HALF_UP);
		long usageMinutes = 0;
		long overtimeMinutes = 0;
		List<Position> positions = new ArrayList<>();
		if (noShow) {
			positions.add(position(PositionKind.NO_SHOW, null, null,
					lockedPrice.multiply(NO_SHOW_FACTOR)));
		} else if (endReason == BookingEndReason.MISSING_CHECKOUT) {
			positions.add(position(PositionKind.BOOKED_USAGE, null, null, lockedPrice));
			positions.add(position(PositionKind.MISSING_CHECKOUT_FEE, null, null,
					MISSING_FEE));
		} else {
			// billed only within the booked interval: a check-in up to 10 min early (check-in window) costs nothing extra
			usageMinutes = roundedMinutes(
					Duration.between(max(actualStart, bookedStart), min(actualEnd, bookedEnd)).toSeconds());
			if (usageMinutes > 0) {
				BigDecimal usageAmount = hourlyPrice.multiply(BigDecimal.valueOf(usageMinutes))
						.divide(BigDecimal.valueOf(60), 8, RoundingMode.HALF_UP);
				positions.add(position(PositionKind.USAGE, usageMinutes, hourlyPrice, usageAmount));
			}
			if (actualEnd.isAfter(bookedEnd.plusSeconds(300))) {
				overtimeMinutes = roundedMinutes(Duration.between(bookedEnd, actualEnd).toSeconds());
				BigDecimal overtimeAmount = hourlyPrice.multiply(BigDecimal.valueOf(overtimeMinutes))
						.multiply(OVERAGE_FACTOR).divide(BigDecimal.valueOf(60), 8, RoundingMode.HALF_UP);
				if (overtimeMinutes > 0) {
					positions.add(position(PositionKind.OVERTIME, overtimeMinutes,
							hourlyPrice.multiply(OVERAGE_FACTOR), overtimeAmount));
				}
			}
		}

		BigDecimal beforeCashRounding = sum(positions);
		BigDecimal roundedTotal = beforeCashRounding.divide(CASH_UNIT, 0, RoundingMode.HALF_UP).multiply(CASH_UNIT)
				.setScale(2, RoundingMode.UNNECESSARY);
		BigDecimal rounding = roundedTotal.subtract(beforeCashRounding);
		if (rounding.compareTo(BigDecimal.ZERO) != 0) {
			positions.add(position(PositionKind.ROUNDING, null, null, rounding));
		}
		return new Breakdown(hourlyPrice, usageMinutes, overtimeMinutes, OVERAGE_FACTOR, NO_SHOW_FACTOR, MISSING_FEE, 5,
				positions, sum(positions));
	}

	private static Position position(PositionKind kind, Long quantityMinutes, BigDecimal rate, BigDecimal amount) {
		return new Position(kind, kind.label(), quantityMinutes, rate,
				amount.setScale(2, RoundingMode.HALF_UP));
	}

	private static BigDecimal sum(List<Position> positions) {
		return positions.stream().map(Position::amount).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2,
				RoundingMode.HALF_UP);
	}

	static long roundedMinutes(long seconds) {
		return seconds <= 0 ? 0 : ((seconds + 899) / 900) * 15;
	}

	private static Instant min(Instant first, Instant second) {
		return first.isBefore(second) ? first : second;
	}

	private static Instant max(Instant first, Instant second) {
		return first.isAfter(second) ? first : second;
	}

	/** Kind of an invoice line with its English label; the label is not read from stored invoices. */
	public enum PositionKind {
		USAGE("Usage"),
		OVERTIME("Overtime (factor 1.5)"),
		NO_SHOW("No-show (50 %)"),
		BOOKED_USAGE("Booked usage"),
		MISSING_CHECKOUT_FEE("Missing check-out fee"),
		ROUNDING("Rounding");

		private final String label;

		PositionKind(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	public record Position(PositionKind kind, String label, Long quantityMinutes, BigDecimal rate, BigDecimal amount) {
	}

	public record Breakdown(BigDecimal hourlyPrice, long usageMinutes, long overtimeMinutes, BigDecimal overtimeFactor,
			BigDecimal noShowFactor, BigDecimal missingCheckoutFee, int graceMinutes, List<Position> positions,
			BigDecimal total) {
		public Breakdown {
			positions = List.copyOf(positions);
		}
	}
}
