package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class P256Test {

	private static final BigInteger P = ((ECFieldFp) P256.PARAMS.getCurve().getField()).getP();

	@Test
	void parsesAndEncodesValidPublicKey() {
		ECPublicKey key = (ECPublicKey) P256.generateKeyPair().getPublic();
		String b64u = P256.encodePublicKeyB64u(key);

		assertThat(b64u).hasSize(P256.PUBLIC_KEY_B64U_LENGTH);
		ECPublicKey parsed = P256.parsePublicKey(b64u);
		assertThat(parsed.getW()).isEqualTo(key.getW());
		assertThat(P256.encodePublicKeyB64u(parsed)).isEqualTo(b64u);
	}

	@Test
	void encodesSmallCoordinatesWithLeadingZeros() {
		for (int i = 0; i < 300; i++) {
			ECPublicKey key = (ECPublicKey) P256.generateKeyPair().getPublic();
			byte[] sec1 = P256.encodePublicKey(key);
			assertThat(sec1).hasSize(65);
			assertThat(P256.parsePublicKey(sec1).getW()).isEqualTo(key.getW());
		}
	}

	@Test
	void rejectsPointNotOnCurve() {
		byte[] sec1 = validSec1();
		sec1[64] ^= 0x01; // change y
		assertThatThrownBy(() -> P256.parsePublicKey(sec1))
			.isInstanceOf(CryptoFormatException.class)
			.hasMessageContaining("not a point on P-256");
	}

	@Test
	void rejectsZeroPoint() {
		byte[] sec1 = new byte[65];
		sec1[0] = 0x04;
		assertThatThrownBy(() -> P256.parsePublicKey(sec1)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsCoordinateNotBelowP() {
		byte[] xIsP = validSec1();
		P256.writeUnsigned(P, xIsP, 1);
		assertThatThrownBy(() -> P256.parsePublicKey(xIsP))
			.isInstanceOf(CryptoFormatException.class)
			.hasMessageContaining("out of range");

		byte[] yIsP = validSec1();
		P256.writeUnsigned(P, yIsP, 33);
		assertThatThrownBy(() -> P256.parsePublicKey(yIsP))
			.isInstanceOf(CryptoFormatException.class)
			.hasMessageContaining("out of range");
	}

	@Test
	void rejectsCompressedAndWrongPrefix() {
		byte[] compressed = Arrays.copyOf(validSec1(), 33);
		compressed[0] = 0x02;
		assertThatThrownBy(() -> P256.parsePublicKey(compressed)).isInstanceOf(CryptoFormatException.class);

		byte[] wrongPrefix = validSec1();
		wrongPrefix[0] = 0x06;
		assertThatThrownBy(() -> P256.parsePublicKey(wrongPrefix)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsWrongLengthAndPaddedB64u() {
		assertThatThrownBy(() -> P256.parsePublicKey(Arrays.copyOf(validSec1(), 64)))
			.isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> P256.parsePublicKey(Base64Url.encode(validSec1()) + "="))
			.isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsKeysOfOtherCurves() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp384r1"));
		ECPublicKey p384 = (ECPublicKey) generator.generateKeyPair().getPublic();
		assertThatThrownBy(() -> P256.encodePublicKey(p384)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void keyIdIsFirst16BytesOfSha256() throws Exception {
		byte[] sec1 = validSec1();
		byte[] expected = Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(sec1), 16);

		String dkid = P256.keyId(sec1);

		assertThat(dkid).hasSize(P256.KEY_ID_LENGTH).isEqualTo(Base64Url.encode(expected));
		assertThat(P256.keyId(P256.parsePublicKey(sec1))).isEqualTo(dkid);
	}

	@Test
	void keyIdRejectsInvalidKey() {
		byte[] sec1 = validSec1();
		sec1[64] ^= 0x01;
		assertThatThrownBy(() -> P256.keyId(sec1)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void readsPkcs8PemAndDerivesPublicKey() {
		KeyPair pair = P256.generateKeyPair();
		String pem = BleTestKeys.pkcs8Pem(pair);

		ECPrivateKey key = P256.parsePrivateKeyPem(pem);

		assertThat(key.getS()).isEqualTo(((ECPrivateKey) pair.getPrivate()).getS());
		assertThat(P256.publicKeyOf(key).getW()).isEqualTo(((ECPublicKey) pair.getPublic()).getW());
	}

	@Test
	void readsPemWithLiteralBackslashN() {
		KeyPair pair = P256.generateKeyPair();
		String singleLine = BleTestKeys.pkcs8Pem(pair).strip().replace("\n", "\\n");

		assertThat(P256.parsePrivateKeyPem(singleLine).getS()).isEqualTo(((ECPrivateKey) pair.getPrivate()).getS());
	}

	@Test
	void rejectsSec1PemWithHint() {
		String sec1Pem = "-----BEGIN EC PRIVATE KEY-----\nAAAA\n-----END EC PRIVATE KEY-----";
		assertThatThrownBy(() -> P256.parsePrivateKeyPem(sec1Pem))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("PKCS#8");
	}

	@Test
	void rejectsOtherCurvePrivateKey() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp384r1"));
		String pem = BleTestKeys.pkcs8Pem(generator.generateKeyPair());
		assertThatThrownBy(() -> P256.parsePrivateKeyPem(pem)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsGarbagePemWithoutLeakingIt() {
		String garbage = "-----BEGIN PRIVATE KEY-----\nc2VjcmV0LXZhbHVl\n-----END PRIVATE KEY-----";
		assertThatThrownBy(() -> P256.parsePrivateKeyPem(garbage))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageNotContaining("c2VjcmV0LXZhbHVl");
		assertThatThrownBy(() -> P256.parsePrivateKeyPem("not a pem")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> P256.parsePrivateKeyPem(" ")).isInstanceOf(IllegalArgumentException.class);
	}

	private static byte[] validSec1() {
		return P256.encodePublicKey((ECPublicKey) P256.generateKeyPair().getPublic());
	}

}
