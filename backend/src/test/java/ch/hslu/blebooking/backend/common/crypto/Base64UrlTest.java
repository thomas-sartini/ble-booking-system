package ch.hslu.blebooking.backend.common.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Base64UrlTest {

	@Test
	void roundTripsAllLengthsWithoutPadding() {
		SecureRandom random = new SecureRandom();
		for (int length = 0; length <= 70; length++) {
			byte[] bytes = new byte[length];
			random.nextBytes(bytes);
			String encoded = Base64Url.encode(bytes);
			assertThat(encoded).doesNotContain("=", "+", "/");
			assertThat(Base64Url.decode(encoded)).isEqualTo(bytes);
		}
	}

	@Test
	void usesUrlAlphabet() {
		assertThat(Base64Url.encode(new byte[] { (byte) 0xfb, (byte) 0xff })).isEqualTo("-_8");
		assertThat(Base64Url.decode("-_8")).containsExactly(0xfb, 0xff);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"AA==", // padding
			"AAA=", // padding
			"AAAA====", // padding
			"+_8", // standard alphabet
			"-/8", // standard alphabet
			"AA AA", // whitespace
			"AAAA\n", // newline
			" AAAA", // leading whitespace
			"AAAAA", // impossible length (4n+1)
			"AB", // non-canonical: unused bits not zero
			"AAB", // non-canonical: unused bits not zero
			"AA.A", // other character
	})
	void rejectsNonStrictInput(String value) {
		assertThatThrownBy(() -> Base64Url.decode(value)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void rejectsNull() {
		assertThatThrownBy(() -> Base64Url.decode(null)).isInstanceOf(CryptoFormatException.class);
	}

	@Test
	void checksExpectedLength() {
		String sixteen = Base64Url.encode(new byte[16]);
		assertThat(Base64Url.decode(sixteen, 16)).hasSize(16);
		assertThatThrownBy(() -> Base64Url.decode(sixteen, 32)).isInstanceOf(CryptoFormatException.class);
	}

}
