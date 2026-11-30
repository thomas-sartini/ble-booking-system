package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

class BleJwsServiceTest {

	private static final String TYP = "bk-ticket+jwt";
	private static final String PAYLOAD = "{\"tid\":7,\"iat\":1764162000,\"ack\":3}";

	private final BleTicketKey key = BleTestKeys.randomKey("tk-test");
	private final BleJwsService jws = new BleJwsService(new BleTicketKeys(key, null));

	@Test
	void signsWithExactHeaderAndVerifies() throws Exception {
		JWTClaimsSet claims = new JWTClaimsSet.Builder().claim("tid", 7L).claim("ack", 3L).build();

		String token = jws.sign(TYP, claims);

		String[] parts = token.split("\\.");
		assertThat(parts).hasSize(3);
		Map<String, Object> header = JSONObjectUtils.parse(new String(Base64Url.decode(parts[0]), StandardCharsets.UTF_8));
		assertThat(header).containsExactlyInAnyOrderEntriesOf(Map.of("alg", "ES256", "kid", "tk-test", "typ", TYP));
		assertThat(Base64Url.decode(parts[2])).hasSize(64);

		JWTClaimsSet verified = jws.verify(token, TYP);
		assertThat(verified.getLongClaim("tid")).isEqualTo(7L);
		assertThat(verified.getLongClaim("ack")).isEqualTo(3L);
	}

	@Test
	void verifiesManuallyBuiltEs256Token() {
		String token = signed("{\"alg\":\"ES256\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\"}", PAYLOAD, key);
		assertThat(jws.verify(token, TYP).getClaim("tid")).isEqualTo(7L);
	}

	@Test
	void verifiesTokensOfNextKey() {
		BleTicketKey next = BleTestKeys.randomKey("tk-next");
		BleJwsService signedWithNext = new BleJwsService(new BleTicketKeys(next, null));
		BleJwsService knowsBoth = new BleJwsService(new BleTicketKeys(key, next));

		String token = signedWithNext.sign(TYP, new JWTClaimsSet.Builder().claim("tid", 1L).build());

		assertThat(knowsBoth.verify(token, TYP).getClaim("tid")).isEqualTo(1L);
	}

	@Test
	void rejectsAlgNone() {
		String header = "{\"alg\":\"none\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\"}";
		String unsigned = b64(header) + "." + b64(PAYLOAD) + ".";
		assertRejected(unsigned);

		// same header with a well-formed 64-byte signature part: rejected because of alg
		String withSignature = b64(header) + "." + b64(PAYLOAD) + "." + Base64Url.encode(validLookingSignature());
		assertRejected(withSignature, "alg");
	}

	@Test
	void rejectsOtherAlgorithms() throws Exception {
		// HS256 with the public key as HMAC secret (classic algorithm confusion)
		SignedJWT hs256 = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("tk-test")
			.type(new JOSEObjectType(TYP)).build(), new JWTClaimsSet.Builder().claim("tid", 7L).build());
		hs256.sign(new MACSigner(padTo32(P256.encodePublicKey(key.publicKey()))));
		assertRejected(hs256.serialize());

		for (String alg : new String[] { "ES384", "ES512", "RS256", "es256", "ES256K" }) {
			String header = "{\"alg\":\"" + alg + "\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\"}";
			assertRejected(signed(header, PAYLOAD, key), "alg");
		}
	}

	@Test
	void rejectsUnknownKid() {
		BleTicketKey other = BleTestKeys.randomKey("tk-other");
		String token = new BleJwsService(new BleTicketKeys(other, null)).sign(TYP, new JWTClaimsSet.Builder().build());
		assertRejected(token, "kid");
	}

	@Test
	void rejectsKnownKidSignedWithOtherKey() {
		BleTicketKey impostor = BleTestKeys.randomKey("tk-test");
		String token = new BleJwsService(new BleTicketKeys(impostor, null)).sign(TYP,
				new JWTClaimsSet.Builder().claim("tid", 7L).build());
		assertRejected(token, "signature");
	}

	@Test
	void rejectsWrongTyp() {
		String update = jws.sign("bk-update+jwt", new JWTClaimsSet.Builder().claim("tid", 7L).build());
		assertRejected(update, "typ");

		String noTyp = signed("{\"alg\":\"ES256\",\"kid\":\"tk-test\"}", PAYLOAD, key);
		assertRejected(noTyp);

		assertThatThrownBy(() -> jws.verify(update, null)).isInstanceOf(JwsVerificationException.class);
	}

	@Test
	void rejectsAdditionalHeaderParameters() {
		String jwk = "{\"alg\":\"ES256\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\",\"jku\":\"https://evil\"}";
		assertRejected(signed(jwk, PAYLOAD, key), "exactly");
		String crit = "{\"alg\":\"ES256\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\",\"crit\":[\"x\"],\"x\":1}";
		assertRejected(signed(crit, PAYLOAD, key), "exactly");
	}

	@Test
	void rejectsKidThatIsNotAString() {
		String header = "{\"alg\":\"ES256\",\"kid\":1,\"typ\":\"" + TYP + "\"}";
		assertRejected(signed(header, PAYLOAD, key), "kid");
	}

	@Test
	void rejectsPaddedOrNonUrlBase64() {
		String token = jws.sign(TYP, new JWTClaimsSet.Builder().claim("tid", 7L).build());
		String[] parts = token.split("\\.");

		// a padded signature (86 chars + "==")
		assertRejected(parts[0] + "." + parts[1] + "." + parts[2] + "==", "encoding");
		// a padded header: re-encode the header so its length needs padding, then add it
		String header = "{\"alg\":\"ES256\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\"}";
		while (header.length() % 3 == 0) {
			header += " ";
		}
		String paddedHeader = java.util.Base64.getUrlEncoder().encodeToString(header.getBytes(StandardCharsets.UTF_8));
		assertThat(paddedHeader).endsWith("=");
		assertRejected(paddedHeader + "." + parts[1] + "." + parts[2], "encoding");
		// standard alphabet instead of url alphabet
		String standard = parts[2].replace('-', '+').replace('_', '/');
		if (!standard.equals(parts[2])) {
			assertRejected(parts[0] + "." + parts[1] + "." + standard, "encoding");
		}
		// whitespace
		assertRejected(parts[0] + "." + parts[1] + " ." + parts[2], "encoding");
	}

	@Test
	void rejectsWrongNumberOfParts() {
		String token = jws.sign(TYP, new JWTClaimsSet.Builder().build());
		String[] parts = token.split("\\.");
		assertRejected(parts[0] + "." + parts[1], "3 parts");
		assertRejected(token + ".", "3 parts");
		assertRejected(token + "." + parts[2], "3 parts");
		assertThatThrownBy(() -> jws.verify(null, TYP)).isInstanceOf(JwsVerificationException.class);
		assertRejected("", "3 parts");
	}

	@Test
	void rejectsTamperedPayload() {
		String token = jws.sign(TYP, new JWTClaimsSet.Builder().claim("ack", 3L).build());
		String[] parts = token.split("\\.");
		String tampered = parts[0] + "." + b64("{\"ack\":4}") + "." + parts[2];
		assertRejected(tampered, "signature");
	}

	@Test
	void rejectsSignatureWithWrongLengthOrOutOfRange() {
		String token = jws.sign(TYP, new JWTClaimsSet.Builder().build());
		String[] parts = token.split("\\.");
		assertRejected(parts[0] + "." + parts[1] + "." + Base64Url.encode(new byte[65]), "encoding");

		byte[] zeroR = Base64Url.decode(parts[2]);
		java.util.Arrays.fill(zeroR, 0, 32, (byte) 0);
		assertRejected(parts[0] + "." + parts[1] + "." + Base64Url.encode(zeroR), "encoding");

		byte[] sIsN = Base64Url.decode(parts[2]);
		P256.writeUnsigned(P256.order(), sIsN, 32);
		assertRejected(parts[0] + "." + parts[1] + "." + Base64Url.encode(sIsN), "encoding");
	}

	@Test
	void rejectsPayloadThatIsNotAnObject() {
		String header = "{\"alg\":\"ES256\",\"kid\":\"tk-test\",\"typ\":\"" + TYP + "\"}";
		assertRejected(signed(header, "[1,2]", key));
	}

	// ------------------------------------------------------------ helpers

	private void assertRejected(String token) {
		assertThatThrownBy(() -> jws.verify(token, TYP)).isInstanceOf(JwsVerificationException.class);
	}

	private void assertRejected(String token, String reason) {
		assertThatThrownBy(() -> jws.verify(token, TYP))
			.isInstanceOf(JwsVerificationException.class)
			.hasMessageContaining(reason);
	}

	/** Builds a JWS with any header and signs it correctly with ES256, to test the header checks in isolation. */
	private static String signed(String headerJson, String payloadJson, BleTicketKey signingKey) {
		String input = b64(headerJson) + "." + b64(payloadJson);
		try {
			Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
			signature.initSign(signingKey.privateKey());
			signature.update(input.getBytes(StandardCharsets.US_ASCII));
			return input + "." + Base64Url.encode(signature.sign());
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static String b64(String json) {
		return Base64Url.encode(json.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] validLookingSignature() {
		byte[] raw = new byte[64];
		P256.writeUnsigned(BigInteger.valueOf(12345), raw, 0);
		P256.writeUnsigned(BigInteger.valueOf(67890), raw, 32);
		return raw;
	}

	private static byte[] padTo32(byte[] bytes) {
		return bytes.length >= 32 ? bytes : java.util.Arrays.copyOf(bytes, 32);
	}

}
