package ch.hslu.blebooking.backend.invoice.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import ch.hslu.blebooking.backend.booking.BookingEndReason;

class InvoicePricingTest {
	private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");
	private static final Instant END = START.plusSeconds(3600);
	@Test
	void noShowRoundsPositionToRappenThenAddsCashRoundingPosition() {
		InvoicePricing.Breakdown breakdown = calculate(new BigDecimal("100.01"), null, null, null, true);

		assertThat(breakdown.positions()).containsExactly(
				position(InvoicePricing.PositionKind.NO_SHOW, "No-show (50 %)", null, null, "50.01"),
				position(InvoicePricing.PositionKind.ROUNDING, "Rounding", null, null, "-0.01"));
		assertKinds(breakdown, InvoicePricing.PositionKind.NO_SHOW, InvoicePricing.PositionKind.ROUNDING);
		assertThat(breakdown.total()).isEqualByComparingTo("50.00");
		assertPositionSum(breakdown);
	}

	@Test
	void missingCheckoutAddsFeeAndRoundingDifferenceAsPosition() {
		InvoicePricing.Breakdown breakdown = calculate(new BigDecimal("100.03"), START, END,
				BookingEndReason.MISSING_CHECKOUT, false);

		assertThat(breakdown.positions()).containsExactly(
				position(InvoicePricing.PositionKind.BOOKED_USAGE, "Booked usage", null, null, "100.03"),
				position(InvoicePricing.PositionKind.MISSING_CHECKOUT_FEE, "Missing check-out fee", null, null,
						"50.00"),
				position(InvoicePricing.PositionKind.ROUNDING, "Rounding", null, null, "0.02"));
		assertKinds(breakdown, InvoicePricing.PositionKind.BOOKED_USAGE,
				InvoicePricing.PositionKind.MISSING_CHECKOUT_FEE, InvoicePricing.PositionKind.ROUNDING);
		assertThat(breakdown.total()).isEqualByComparingTo("150.05");
		assertPositionSum(breakdown);
	}

	@Test
	void actualUsageRoundsUpToQuarterHours() {
		InvoicePricing.Breakdown breakdown = calculate(new BigDecimal("60.00"), START,
				START.plusSeconds(6 * 60), BookingEndReason.CHECK_OUT, false);

		assertThat(breakdown.positions()).containsExactly(
				position(InvoicePricing.PositionKind.USAGE, "Usage", 15L, "60.00000000", "15.00"));
		assertKinds(breakdown, InvoicePricing.PositionKind.USAGE);
		assertThat(breakdown.total()).isEqualByComparingTo("15.00");
		assertPositionSum(breakdown);
	}

	@Test
	void earlyCheckInIsNotBilledBeforeTheBookedStart() {
		// check-in opens 10 min before the start; using the whole booking costs the booked price, not 75 min
		InvoicePricing.Breakdown breakdown = calculate(new BigDecimal("60.00"), START.minusSeconds(9 * 60), END,
				BookingEndReason.CHECK_OUT, false);

		assertThat(breakdown.positions()).containsExactly(
				position(InvoicePricing.PositionKind.USAGE, "Usage", 60L, "60.00000000", "60.00"));
		assertThat(breakdown.usageMinutes()).isEqualTo(60);
		assertPositionSum(breakdown);
	}

	@Test
	void overtimeGraceBoundariesFourFiveAndSixMinutes() {
		for (int minutes : List.of(4, 5)) {
			InvoicePricing.Breakdown breakdown = calculate(new BigDecimal("60.00"), START,
					END.plusSeconds(minutes * 60L), BookingEndReason.CHECK_OUT, false);
			assertThat(breakdown.total()).isEqualByComparingTo("60.00");
			assertThat(breakdown.positions()).noneMatch(position -> position.kind() == InvoicePricing.PositionKind.OVERTIME);
			assertKinds(breakdown, InvoicePricing.PositionKind.USAGE);
			assertPositionSum(breakdown);
		}

		InvoicePricing.Breakdown sixMinutes = calculate(new BigDecimal("60.00"), START,
				END.plusSeconds(6 * 60L), BookingEndReason.AUTO_END, false);
		assertThat(sixMinutes.positions()).contains(
				position(InvoicePricing.PositionKind.OVERTIME, "Overtime (factor 1.5)", 15L, "90.000000000", "22.50"));
		assertKinds(sixMinutes, InvoicePricing.PositionKind.USAGE, InvoicePricing.PositionKind.OVERTIME);
		assertThat(sixMinutes.total()).isEqualByComparingTo("82.50");
		assertPositionSum(sixMinutes);
	}

	@Test
	void addsRoundingPositionOnlyWhenCashRoundingChangesAmount() {
		InvoicePricing.Breakdown rounded = calculate(new BigDecimal("100.03"), START, END,
				BookingEndReason.MISSING_CHECKOUT, false);
		InvoicePricing.Breakdown exact = calculate(new BigDecimal("100.00"), START, END,
				BookingEndReason.MISSING_CHECKOUT, false);

		assertThat(rounded.positions()).anyMatch(position -> position.kind() == InvoicePricing.PositionKind.ROUNDING);
		assertKinds(rounded, InvoicePricing.PositionKind.BOOKED_USAGE,
				InvoicePricing.PositionKind.MISSING_CHECKOUT_FEE, InvoicePricing.PositionKind.ROUNDING);
		assertThat(exact.positions()).noneMatch(position -> position.kind() == InvoicePricing.PositionKind.ROUNDING);
		assertKinds(exact, InvoicePricing.PositionKind.BOOKED_USAGE,
				InvoicePricing.PositionKind.MISSING_CHECKOUT_FEE);
		assertPositionSum(rounded);
		assertPositionSum(exact);
	}

	private InvoicePricing.Breakdown calculate(BigDecimal lockedPrice, Instant actualStart, Instant actualEnd,
			BookingEndReason reason, boolean noShow) {
		return InvoicePricing.calculate(lockedPrice, START, END, actualStart, actualEnd, reason, noShow);
	}

	private void assertPositionSum(InvoicePricing.Breakdown breakdown) {
		BigDecimal sum = breakdown.positions().stream().map(InvoicePricing.Position::amount)
				.reduce(BigDecimal.ZERO, BigDecimal::add);
		assertThat(sum).isEqualByComparingTo(breakdown.total());
	}

	private InvoicePricing.Position position(InvoicePricing.PositionKind kind, String label, Long quantityMinutes,
			String rate, String amount) {
		return new InvoicePricing.Position(kind, label, quantityMinutes,
				rate == null ? null : new BigDecimal(rate), new BigDecimal(amount));
	}

	private void assertKinds(InvoicePricing.Breakdown breakdown, InvoicePricing.PositionKind... expected) {
		assertThat(breakdown.positions()).extracting(InvoicePricing.Position::kind).containsExactly(expected);
	}
}
