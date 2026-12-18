package ch.hslu.blebooking.backend.booking;

/**
 * Whether the terminal clock was trusted when it wrote a receipt, field {@code tq} (docs/specs/ble/protocol.md).
 * Stored in receipt.time_quality as its {@link #code()}.
 */
public enum TimeQuality {

	TRUSTED("T"),
	UNTRUSTED("U");

	private final String code;

	TimeQuality(String code) {
		this.code = code;
	}

	/** The wire and database value, {@code "T"} or {@code "U"}. */
	public String code() {
		return code;
	}

	/** @throws IllegalArgumentException for anything but {@code "T"} or {@code "U"} */
	public static TimeQuality ofCode(String code) {
		for (TimeQuality quality : values()) {
			if (quality.code.equals(code)) {
				return quality;
			}
		}
		throw new IllegalArgumentException("Unknown time quality: " + code);
	}

}
