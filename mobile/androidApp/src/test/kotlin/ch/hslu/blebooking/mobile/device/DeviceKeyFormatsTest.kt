package ch.hslu.blebooking.mobile.device

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.signers.PlainDSAEncoding
import org.bouncycastle.crypto.signers.StandardDSAEncoding
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64

class DeviceKeyFormatsTest {
    private val order = ECNamedCurveTable.getByName("secp256r1").n

    @Test fun interoperatesWithSharedDeviceProofVector() {
        val vectors = Json.parseToJsonElement(File(checkNotNull(System.getProperty("ble.testVectors"))).readText()).jsonObject
        val device = vectors.getValue("keys").jsonObject.getValue("device").jsonObject
        val proof = vectors.getValue("proof").jsonObject
        val sec1 = Base64.getUrlDecoder().decode(device.getValue("public_b64u").jsonPrimitive.content)
        val parameters = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val point = ECPoint(BigInteger(1, sec1.copyOfRange(1, 33)), BigInteger(1, sec1.copyOfRange(33, 65)))
        val publicKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))
        assertArrayEquals(sec1, DeviceKeyFormats.publicKeySec1(publicKey))
        val raw = Base64.getUrlDecoder().decode(proof.getValue("sig_b64u").jsonPrimitive.content)
        val (r, s) = PlainDSAEncoding.INSTANCE.decode(order, raw)
        val der = StandardDSAEncoding.INSTANCE.encode(order, r, s)
        assertArrayEquals(raw, DeviceKeyFormats.signatureRaw(der))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(proof.getValue("string").jsonPrimitive.content.toByteArray())
        assertTrue(verifier.verify(der))
    }

    @Test fun handlesDerSignPaddingAndFixedWidthZeros() {
        val r = BigInteger.ONE.shiftLeft(255)
        val s = BigInteger.ONE
        val raw = DeviceKeyFormats.signatureRaw(StandardDSAEncoding.INSTANCE.encode(order, r, s))
        assertEquals(64, raw.size)
        assertEquals(0x80.toByte(), raw[0])
        assertTrue(raw.copyOfRange(1, 63).all { it == 0.toByte() })
        assertEquals(1.toByte(), raw[63])
    }

    @Test fun rejectsMalformedAndOutOfRangeSignatures() {
        val valid = StandardDSAEncoding.INSTANCE.encode(order, BigInteger.ONE, BigInteger.ONE)
        val zero = StandardDSAEncoding.INSTANCE.encode(order, BigInteger.ZERO, BigInteger.ONE)
        val oversized = StandardDSAEncoding.INSTANCE.encode(null, order, BigInteger.ONE)
        listOf(byteArrayOf(), valid.copyOf(valid.size - 1), valid + byteArrayOf(0), zero, oversized).forEach {
            assertThrows(Exception::class.java) { DeviceKeyFormats.signatureRaw(it) }
        }
    }

    @Test fun rejectsDifferentCurve() {
        val publicKey = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }.generateKeyPair().public
        assertThrows(IllegalArgumentException::class.java) { DeviceKeyFormats.publicKeySec1(publicKey) }
    }
}
