package ch.hslu.blebooking.backend.ticket.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import ch.hslu.blebooking.backend.booking.ReceiptType;
import ch.hslu.blebooking.backend.booking.TerminalReceipt;
import ch.hslu.blebooking.backend.booking.TimeQuality;
import ch.hslu.blebooking.backend.common.crypto.EcdsaSignatures;
import ch.hslu.blebooking.backend.common.crypto.P256;
import ch.hslu.blebooking.backend.ticket.internal.ReceiptFormat.InvalidReceiptException;
import ch.hslu.blebooking.backend.ticket.internal.ReceiptFormat.ParsedReceipt;

/**
 * Receipt format, {@code RCPT} signing string and signature against the shared test vectors
 * (tools/ble-ref/ble-test-vectors.json, sections {@code receipt} and {@code negative}; docs/api/ble-protocol.md §4, §9.6,
 * §17).
 */
class ReceiptFormatTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Path VECTORS = Path.of("..", "tools", "ble-ref", "ble-test-vectors.json");

	private static JsonNode vectors;
	private static ECPublicKey terminalKey;

	@BeforeAll
	static void loadVectors() {
		vectors = JSON.readTree(VECTORS.toFile());
		terminalKey = P256.parsePublicKey(vectors.at("/keys/terminal/public_b64u").stringValue());
	}

	static Stream<Arguments> validVectors() {
		JsonNode receipt = vectors.get("receipt");
		List<Arguments> all = new ArrayList<>();
		all.add(Arguments.of("check_in", receipt.get("json"), receipt.get("string").stringValue()));
		all.add(Arguments.of("check_in high-S", receipt.at("/high_s_variant/json"), receipt.get("string").stringValue()));
		for (JsonNode variant : receipt.get("variants")) {
			all.add(Arguments.of(variant.get("name").stringValue(), variant.get("json"),
					variant.get("string").stringValue()));
		}
		return all.stream();
	}

	static Stream<Arguments> negativeVectors() {
		List<Arguments> all = new ArrayList<>();
		for (JsonNode negative : vectors.get("negative")) {
			if ("receipt".equals(negative.get("kind").stringValue())) {
				all.add(Arguments.of(negative.get("id").stringValue(), negative.get("receipt")));
			}
		}
		assertThat(all).hasSizeGreaterThanOrEqualTo(5);
		return all.stream();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("validVectors")
	void validVectorsHaveTheSigningStringAndAValidSignature(String name, JsonNode json, String signingString) {
		ParsedReceipt parsed = ReceiptFormat.parse(json);

		assertThat(parsed.signingString()).isEqualTo(signingString);
		assertThat(EcdsaSignatures.verify(terminalKey, parsed.signingString(), parsed.sig())).isTrue();
		assertThat(parsed.tid()).isEqualTo(vectors.at("/keys/terminal/tid").longValue());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("negativeVectors")
	void negativeVectorsAreRejected(String id, JsonNode json) {
		boolean valid;
		try {
			ParsedReceipt parsed = ReceiptFormat.parse(json);
			valid = EcdsaSignatures.verify(terminalKey, parsed.signingString(), parsed.sig());
		}
		catch (InvalidReceiptException e) {
			valid = false;
		}
		assertThat(valid).isFalse();
	}

	@Test
	void checkInVectorBecomesATerminalReceipt() {
		JsonNode json = vectors.at("/receipt/json");

		TerminalReceipt receipt = ReceiptFormat.parse(json).toTerminalReceipt();

		assertThat(receipt.terminalId()).isEqualTo(7);
		assertThat(receipt.eventNumber()).isEqualTo(1);
		assertThat(receipt.type()).isEqualTo(ReceiptType.CHECK_IN);
		assertThat(receipt.operationId()).isEqualTo(UUID.fromString("5f0c3d1e-7a2b-4c9d-8e1f-0a3b5c7d9e2f"));
		assertThat(receipt.ticketJti()).isEqualTo(UUID.fromString("9b1e6c2a-4f3d-4a8e-9c71-2d5b8e0f1a34"));
		assertThat(receipt.bookingId()).isEqualTo(1234);
		assertThat(receipt.deviceKeyId()).isEqualTo("6eKELOPC1xF8xKNJWprDIQ");
		assertThat(receipt.receiptTime()).isEqualTo(Instant.ofEpochSecond(1795698060));
		assertThat(receipt.timeQuality()).isEqualTo(TimeQuality.TRUSTED);
		assertThat(receipt.signature()).isEqualTo(json.get("sig").stringValue());
		assertThat(JSON.readTree(receipt.raw())).isEqualTo(json);
	}

	@Test
	void autoEndHasNoOperationAndNoTicket() {
		TerminalReceipt receipt = ReceiptFormat.parse(vectors.at("/receipt/variants/1/json")).toTerminalReceipt();

		assertThat(receipt.type()).isEqualTo(ReceiptType.AUTO_END);
		assertThat(receipt.operationId()).isNull();
		assertThat(receipt.ticketJti()).isNull();
	}

	@Test
	void unknownFieldsAreIgnored() {
		ObjectNode json = checkIn();
		json.put("extra", "ignored");

		ParsedReceipt parsed = ReceiptFormat.parse(json);

		assertThat(EcdsaSignatures.verify(terminalKey, parsed.signingString(), parsed.sig())).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "v", "tid", "rid", "en", "op", "act", "bid", "dkid", "jti", "ts", "tq", "sig" })
	void everyFieldIsRequired(String field) {
		ObjectNode json = checkIn();
		json.remove(field);

		assertThatThrownBy(() -> ReceiptFormat.parse(json)).isInstanceOf(InvalidReceiptException.class);
	}

	@Test
	void wrongTypesAndValuesAreRejected() {
		assertInvalid(checkIn().put("v", 2));
		assertInvalid(checkIn().put("tid", "7"));
		assertInvalid(checkIn().put("en", 1.5));
		assertInvalid(checkIn().put("en", 0));
		assertInvalid(checkIn().put("bid", -1));
		assertInvalid(checkIn().put("ts", -1));
		assertInvalid(checkIn().put("ts", 253_402_300_800L));
		assertInvalid(checkIn().put("tid", new java.math.BigInteger("9223372036854775808")));
		assertInvalid(checkIn().put("act", "check_in"));
		assertInvalid(checkIn().put("tq", "X"));
		assertInvalid(checkIn().put("sig", 5));
		// UUIDs only in their lowercase canonical form, so the signing string is the one the terminal signed
		assertInvalid(checkIn().put("op", "5F0C3D1E-7A2B-4C9D-8E1F-0A3B5C7D9E2F"));
		assertInvalid(checkIn().put("op", "-"));
		assertInvalid(checkIn().put("jti", "-"));
		// dkid: 22 chars strict b64u
		assertInvalid(checkIn().put("dkid", "6eKELOPC1xF8xKNJWprDI"));
		assertInvalid(checkIn().put("dkid", "6eKELOPC1xF8xKNJWprDIR"));
		// op and jti per act
		ObjectNode checkOut = checkIn().put("act", "CHECK_OUT");
		assertInvalid(checkOut);
		ObjectNode autoEnd = checkIn().put("act", "AUTO_END").put("jti", "-");
		assertInvalid(autoEnd);
		assertInvalid(JSON.readTree("[1, 2]"));
		assertInvalid(JSON.readTree("\"receipt\""));
	}

	@Test
	void positiveOrNullEchoesOnlyValidNumbers() {
		assertThat(ReceiptFormat.positiveOrNull(checkIn(), "tid")).isEqualTo(7L);
		assertThat(ReceiptFormat.positiveOrNull(checkIn().put("tid", "7"), "tid")).isNull();
		assertThat(ReceiptFormat.positiveOrNull(checkIn().put("en", 0), "en")).isNull();
		assertThat(ReceiptFormat.positiveOrNull(JSON.readTree("[]"), "tid")).isNull();
		assertThat(ReceiptFormat.positiveOrNull(null, "tid")).isNull();
	}

	private static ObjectNode checkIn() {
		return (ObjectNode) vectors.at("/receipt/json").deepCopy();
	}

	private static void assertInvalid(JsonNode json) {
		assertThatThrownBy(() -> ReceiptFormat.parse(json)).isInstanceOf(InvalidReceiptException.class);
	}

}
