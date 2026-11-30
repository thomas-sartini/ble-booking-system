package ch.hslu.blebooking.backend.common.crypto;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Signs and verifies the backend-signed objects of the BLE protocol (docs/api/ble-protocol.md §6): JWS compact
 * serialization, {@code alg ES256}, header exactly {@code {"alg":"ES256","kid":"<kid>","typ":"<typ>"}}.
 * <p>
 * Signing always uses the current key. Verification follows §3.3: exactly three strict {@code b64u} parts, header
 * with exactly {@code alg}, {@code kid} and {@code typ}, {@code alg} exactly {@code ES256} (so {@code none} and every
 * other algorithm are rejected), the expected {@code typ}, a known {@code kid}, {@code r} and {@code s} in
 * {@code [1, n−1]} and a valid signature. Claim checks (times, IDs) belong to the caller.
 */
@Service
public class BleJwsService {

	private static final Set<String> HEADER_PARAMETERS = Set.of("alg", "kid", "typ");

	private final BleTicketKeys keys;

	public BleJwsService(BleTicketKeys keys) {
		this.keys = keys;
	}

	/**
	 * Signs {@code claims} with the current key.
	 * @param typ the {@code typ} header, e.g. {@code bk-ticket+jwt}
	 * @return the JWS compact serialization
	 */
	public String sign(String typ, JWTClaimsSet claims) {
		BleTicketKey key = keys.current();
		JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256)
			.keyID(key.kid())
			.type(new JOSEObjectType(typ))
			.build();
		SignedJWT jwt = new SignedJWT(header, claims);
		try {
			jwt.sign(new ECDSASigner(key.privateKey()));
		}
		catch (JOSEException e) {
			throw new IllegalStateException("Failed to sign BLE JWS", e);
		}
		return jwt.serialize();
	}

	/**
	 * Verifies a backend-signed JWS and returns its claims.
	 * @param expectedTyp the {@code typ} the header must have
	 * @throws JwsVerificationException if any check fails
	 */
	public JWTClaimsSet verify(String jws, String expectedTyp) {
		if (jws == null) {
			throw new JwsVerificationException("JWS is missing");
		}
		String[] parts = jws.split("\\.", -1);
		if (parts.length != 3) {
			throw new JwsVerificationException("JWS must have exactly 3 parts");
		}
		byte[] headerBytes;
		byte[] payloadBytes;
		byte[] signature;
		try {
			headerBytes = Base64Url.decode(parts[0]);
			payloadBytes = Base64Url.decode(parts[1]);
			signature = Base64Url.decode(parts[2], EcdsaSignatures.RAW_LENGTH);
			EcdsaSignatures.requireValidRaw(signature);
		}
		catch (CryptoFormatException e) {
			throw new JwsVerificationException("JWS encoding invalid: " + e.getMessage(), e);
		}

		BleTicketKey key = checkHeader(headerBytes, expectedTyp);

		try {
			JWSObject object = JWSObject.parse(jws);
			if (!object.verify(new ECDSAVerifier(key.publicKey()))) {
				throw new JwsVerificationException("JWS signature invalid");
			}
		}
		catch (ParseException | JOSEException | IllegalStateException e) {
			throw new JwsVerificationException("JWS signature invalid", e);
		}

		try {
			return JWTClaimsSet.parse(new String(payloadBytes, StandardCharsets.UTF_8));
		}
		catch (ParseException e) {
			throw new JwsVerificationException("JWS payload is not a JSON claims object", e);
		}
	}

	private BleTicketKey checkHeader(byte[] headerBytes, String expectedTyp) {
		Map<String, Object> header;
		try {
			header = JSONObjectUtils.parse(new String(headerBytes, StandardCharsets.UTF_8));
		}
		catch (ParseException e) {
			throw new JwsVerificationException("JWS header is not a JSON object", e);
		}
		if (!"ES256".equals(header.get("alg"))) {
			throw new JwsVerificationException("JWS alg must be ES256");
		}
		if (!HEADER_PARAMETERS.equals(header.keySet())) {
			throw new JwsVerificationException("JWS header must contain exactly alg, kid and typ");
		}
		if (expectedTyp == null || !expectedTyp.equals(header.get("typ"))) {
			throw new JwsVerificationException("JWS typ is not the expected one");
		}
		if (!(header.get("kid") instanceof String kid)) {
			throw new JwsVerificationException("JWS kid must be a string");
		}
		return keys.find(kid).orElseThrow(() -> new JwsVerificationException("JWS kid is unknown"));
	}

}
