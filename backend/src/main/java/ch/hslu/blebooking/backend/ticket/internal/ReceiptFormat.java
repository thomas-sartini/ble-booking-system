package ch.hslu.blebooking.backend.ticket.internal;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.crypto.Base64Url;
import ch.hslu.blebooking.backend.common.crypto.CryptoFormatException;
import ch.hslu.blebooking.backend.common.crypto.P256;

/**
 * Format of an uploaded receipt (docs/api/ble-protocol.md §9.6) and its {@code RCPT} signing string (§4).
 * <p>
 * Required fields must be present with the right JSON type; unknown fields are ignored (§3.2). The values are checked
 * as strictly as the signing string needs them to be: only one text form per value is accepted, so the string the
 * backend rebuilds is the one the terminal signed.
 */
final class ReceiptFormat {

	static final int VERSION = 1;
	static final String MISSING = "-";

	/** Canonical lowercase UUID text, as the terminal copies it into the signing string (§3.1). */
	private static final Pattern UUID_TEXT =
			Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
	private static final int DKID_BYTES = 16;
	/** 9999-12-31T23:59:59Z: keeps {@code ts} within what Instant and PostgreSQL store. */
	private static final long MAX_TS = 253_402_300_799L;

	private ReceiptFormat() {
	}

	/**
	 * A receipt with a valid format; the signature is not yet checked.
	 *
	 * @param op  {@code op} as sent, {@code "-"} for AUTO_END
	 * @param jti {@code jti} as sent, {@code "-"} unless CHECK_IN
	 */
	record ParsedReceipt(long tid, long rid, long en, String op, ReceiptType act, long bid, String dkid, String jti,
			long ts, TimeQuality tq, String sig, String raw) {

		/** {@code BLEBK1|RCPT|<tid>|<rid>|<en>|<op or ->|<act>|<bid>|<dkid>|<jti or ->|<ts>|<tq>} (§4). */
		String signingString() {
			return String.join("|", "BLEBK1", "RCPT", Long.toString(tid), Long.toString(rid), Long.toString(en), op,
					act.name(), Long.toString(bid), dkid, jti, Long.toString(ts), tq.code());
		}

		TerminalReceipt toTerminalReceipt() {
			return new TerminalReceipt(tid, en, act, MISSING.equals(op) ? null : UUID.fromString(op),
					MISSING.equals(jti) ? null : UUID.fromString(jti), bid, dkid, Instant.ofEpochSecond(ts), tq, sig,
					raw);
		}

	}

	/** The receipt does not have the format of §9.6. The message names the first problem, for the server log. */
	static final class InvalidReceiptException extends RuntimeException {

		InvalidReceiptException(String message) {
			super(message, null, false, false);
		}

	}

	/**
	 * Reads an integer field that is at least {@code 1}, or {@code null} if it is missing or not such an integer. Used
	 * to echo {@code tid} and {@code en} in the result even when the rest of the receipt is invalid.
	 */
	static Long positiveOrNull(JsonNode receipt, String field) {
		if (receipt == null || !receipt.isObject()) {
			return null;
		}
		JsonNode value = receipt.get(field);
		if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) {
			return null;
		}
		return value.longValue();
	}

	static ParsedReceipt parse(JsonNode receipt) {
		if (receipt == null || !receipt.isObject()) {
			throw new InvalidReceiptException("receipt is not a JSON object");
		}
		if (integer(receipt, "v", 0) != VERSION) {
			throw new InvalidReceiptException("v must be " + VERSION);
		}
		long tid = integer(receipt, "tid", 1);
		long rid = integer(receipt, "rid", 1);
		long en = integer(receipt, "en", 1);
		ReceiptType act = act(text(receipt, "act"));
		long bid = integer(receipt, "bid", 1);
		long ts = integer(receipt, "ts", 0);
		if (ts > MAX_TS) {
			throw new InvalidReceiptException("ts is too large");
		}
		TimeQuality tq = timeQuality(text(receipt, "tq"));
		String sig = text(receipt, "sig");

		String op = text(receipt, "op");
		if (act == ReceiptType.AUTO_END ? !MISSING.equals(op) : !isUuid(op)) {
			throw new InvalidReceiptException("op must be \"-\" for AUTO_END and a UUID otherwise");
		}
		String jti = text(receipt, "jti");
		if (act == ReceiptType.CHECK_IN ? !isUuid(jti) : !MISSING.equals(jti)) {
			throw new InvalidReceiptException("jti must be a UUID for CHECK_IN and \"-\" otherwise");
		}
		String dkid = text(receipt, "dkid");
		if (dkid.length() != P256.KEY_ID_LENGTH) {
			throw new InvalidReceiptException("dkid must have " + P256.KEY_ID_LENGTH + " chars");
		}
		try {
			Base64Url.decode(dkid, DKID_BYTES);
		}
		catch (CryptoFormatException e) {
			throw new InvalidReceiptException("dkid is not strict b64u");
		}
		return new ParsedReceipt(tid, rid, en, op, act, bid, dkid, jti, ts, tq, sig, receipt.toString());
	}

	private static long integer(JsonNode receipt, String field, long min) {
		JsonNode value = receipt.get(field);
		if (value == null || !value.isIntegralNumber() || !value.canConvertToLong()) {
			throw new InvalidReceiptException(field + " must be an integer");
		}
		if (value.longValue() < min) {
			throw new InvalidReceiptException(field + " must be at least " + min);
		}
		return value.longValue();
	}

	private static String text(JsonNode receipt, String field) {
		JsonNode value = receipt.get(field);
		if (value == null || !value.isString()) {
			throw new InvalidReceiptException(field + " must be a string");
		}
		return value.stringValue();
	}

	private static ReceiptType act(String value) {
		for (ReceiptType type : ReceiptType.values()) {
			if (type.name().equals(value)) {
				return type;
			}
		}
		throw new InvalidReceiptException("act must be CHECK_IN, CHECK_OUT or AUTO_END");
	}

	private static TimeQuality timeQuality(String value) {
		try {
			return TimeQuality.ofCode(value);
		}
		catch (IllegalArgumentException e) {
			throw new InvalidReceiptException("tq must be T or U");
		}
	}

	private static boolean isUuid(String value) {
		return UUID_TEXT.matcher(value).matches();
	}

}
