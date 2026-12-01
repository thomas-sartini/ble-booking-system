package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class EcdsaSignaturesTest {

	private static final byte[] DATA = "BLEBK1|PROOF|test".getBytes(StandardCharsets.UTF_8);

	@Test
	void derFromJavaConvertsToRawThatVerifiesInP1363Format() throws Exception {
		KeyPair pair = P256.generateKeyPair();
		// many runs, so short r/s (leading zero bytes) and high-bit r/s (DER sign byte) both occur
		for (int i = 0; i < 300; i++) {
			Signature signer = Signature.getInstance("SHA256withECDSA");
			signer.initSign(pair.getPrivate());
			signer.update(DATA);
			byte[] der = signer.sign();

			byte[] raw = EcdsaSignatures.derToRaw(der);

			assertThat(raw).hasSize(64);
			assertThat(Base64Url.encode(raw)).hasSize(EcdsaSignatures.RAW_B64U_LENGTH);
			Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
			verifier.initVerify(pair.getPublic());
			verifier.update(DATA);
			assertThat(verifier.verify(raw)).isTrue();
			assertThat(EcdsaSignatures.rawToDer(raw)).isEqualTo(der);
		}
	}

	@Test
	void rawFromP1363ConvertsToDerThatJavaVerifies() throws Exception {
		KeyPair pair = P256.generateKeyPair();
		for (int i = 0; i < 300; i++) {
			Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
			signer.initSign(pair.getPrivate());
			signer.update(DATA);
			byte[] raw = signer.sign();

			byte[] der = EcdsaSignatures.rawToDer(raw);

			Signature verifier = Signature.getInstance("SHA256withECDSA");
			verifier.initVerify(pair.getPublic());
			verifier.update(DATA);
			assertThat(verifier.verify(der)).isTrue();
			assertThat(EcdsaSignatures.derToRaw(der)).isEqualTo(raw);
		}
	}

	@Test
	void acceptsHighS() {
		BigInteger n = P256.order();
		byte[] raw = raw(BigInteger.ONE, n.subtract(BigInteger.ONE));
		EcdsaSignatures.requireValidRaw(raw);
		assertThat(EcdsaSignatures.derToRaw(EcdsaSignatures.rawToDer(raw))).isEqualTo(raw);
	}

	@Test
	void rejectsRawOutOfRange() {
		BigInteger n = P256.order();
		assertThatThrownBy(() -> EcdsaSignatures.requireValidRaw(raw(BigInteger.ZERO, BigInteger.ONE)))
			.isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> EcdsaSignatures.requireValidRaw(raw(BigInteger.ONE, BigInteger.ZERO)))
			.isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> EcdsaSignatures.requireValidRaw(raw(n, BigInteger.ONE)))
			.isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> EcdsaSignatures.rawToDer(raw(BigInteger.ONE, n)))
			.isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsRawWithWrongLength() {
		assertThatThrownBy(() -> EcdsaSignatures.requireValidRaw(new byte[63]))
			.isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> EcdsaSignatures.rawToDer(new byte[65])).isInstanceOf(CryptoFormatException.class);
		assertThatThrownBy(() -> EcdsaSignatures.requireValidRaw(null)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsMalformedDer() {
		byte[] good = EcdsaSignatures.rawToDer(raw(BigInteger.valueOf(5), BigInteger.valueOf(7)));
		// 30 06 02 01 05 02 01 07
		assertThat(EcdsaSignatures.derToRaw(good)).hasSize(64);

		byte[] trailing = Arrays.copyOf(good, good.length + 1);
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(trailing)).isInstanceOf(CryptoFormatException.class);

		byte[] wrongTag = good.clone();
		wrongTag[0] = 0x31;
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(wrongTag)).isInstanceOf(CryptoFormatException.class);

		byte[] notMinimal = { 0x30, 0x07, 0x02, 0x02, 0x00, 0x05, 0x02, 0x01, 0x07 };
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(notMinimal)).isInstanceOf(CryptoFormatException.class);

		byte[] negative = { 0x30, 0x06, 0x02, 0x01, (byte) 0x85, 0x02, 0x01, 0x07 };
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(negative)).isInstanceOf(CryptoFormatException.class);

		byte[] zero = { 0x30, 0x06, 0x02, 0x01, 0x00, 0x02, 0x01, 0x07 };
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(zero)).isInstanceOf(CryptoFormatException.class);

		byte[] wrongLength = good.clone();
		wrongLength[1] = 0x07;
		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(wrongLength)).isInstanceOf(CryptoFormatException.class);

		assertThatThrownBy(() -> EcdsaSignatures.derToRaw(new byte[3])).isInstanceOf(CryptoFormatException.class);
	}

	private static byte[] raw(BigInteger r, BigInteger s) {
		byte[] raw = new byte[64];
		P256.writeUnsigned(r, raw, 0);
		P256.writeUnsigned(s, raw, 32);
		return raw;
	}

}
