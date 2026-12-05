package ch.hslu.blebooking.backend.booking;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A terminal receipt whose format, terminal and signature the caller has already checked
 * (docs/api/ble-protocol.md §9.6, §13.1 steps 1–2), ready to be stored.
 *
 * @param terminalId  {@code tid}
 * @param eventNumber {@code en}, at least 1
 * @param type        {@code act}
 * @param operationId {@code op}; {@code null} exactly for AUTO_END
 * @param ticketJti   {@code jti}; set exactly for CHECK_IN
 * @param bookingId   {@code bid}
 * @param deviceKeyId {@code dkid}
 * @param receiptTime {@code ts}
 * @param timeQuality {@code tq}
 * @param signature   {@code sig}, b64u
 * @param raw         the receipt JSON as uploaded
 */
public record TerminalReceipt(long terminalId, long eventNumber, ReceiptType type, UUID operationId, UUID ticketJti,
		long bookingId, String deviceKeyId, Instant receiptTime, TimeQuality timeQuality, String signature,
		String raw) {

	public TerminalReceipt {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(deviceKeyId, "deviceKeyId");
		Objects.requireNonNull(receiptTime, "receiptTime");
		Objects.requireNonNull(timeQuality, "timeQuality");
		Objects.requireNonNull(signature, "signature");
		Objects.requireNonNull(raw, "raw");
		if (eventNumber < 1) {
			throw new IllegalArgumentException("eventNumber must be at least 1");
		}
		if ((operationId == null) != (type == ReceiptType.AUTO_END)) {
			throw new IllegalArgumentException("operationId is missing exactly for AUTO_END");
		}
		if ((ticketJti != null) != (type == ReceiptType.CHECK_IN)) {
			throw new IllegalArgumentException("ticketJti is set exactly for CHECK_IN");
		}
	}

}
