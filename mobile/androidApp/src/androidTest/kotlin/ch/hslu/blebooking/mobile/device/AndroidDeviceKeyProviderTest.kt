package ch.hslu.blebooking.mobile.device

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.crypto.KeyPairPresence
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.signers.PlainDSAEncoding
import org.bouncycastle.crypto.signers.StandardDSAEncoding
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidDeviceKeyProviderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val provider = AndroidDeviceKeyProvider(context)
    private val aliases = mutableListOf<String>()
    private fun alias(): String = DeviceKeyProvider.aliasForUser(
        UUID.randomUUID().mostSignificantBits.and(Long.MAX_VALUE).coerceAtLeast(1)
    ).also(aliases::add)

    @After fun cleanUp() { aliases.forEach(provider::deleteKeyPair) }

    @Test fun persistsAndSignsWithoutExportingPrivateKey() {
        val alias = alias()
        provider.generateKeyPair(alias)
        val publicKey = provider.getPublicKey(alias)
        val reopened = AndroidDeviceKeyProvider(context)
        assertEquals(KeyPairPresence.PRESENT, reopened.hasKeyPair(alias))
        assertArrayEquals(publicKey, reopened.getPublicKey(alias))
        assertEquals(65, publicKey.size)
        assertEquals(4.toByte(), publicKey[0])
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        assertNull(store.getKey(alias, null).encoded)
        val data = "BLEBK1 test payload".toByteArray()
        val raw = reopened.sign(alias, data)
        assertEquals(64, raw.size)
        val order = ECNamedCurveTable.getByName("secp256r1").n
        val (r, s) = PlainDSAEncoding.INSTANCE.decode(order, raw)
        val der = StandardDSAEncoding.INSTANCE.encode(order, r, s)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(store.getCertificate(alias).publicKey)
        verifier.update(data)
        assertTrue(verifier.verify(der))
        verifier.update("tampered".toByteArray())
        assertFalse(verifier.verify(der))
    }

    @Test fun isolatesUsersAndDeletesIdempotently() {
        val first = alias()
        val second = alias()
        provider.generateKeyPair(first)
        provider.generateKeyPair(second)
        val secondPublic = provider.getPublicKey(second)
        assertFalse(provider.getPublicKey(first).contentEquals(secondPublic))
        provider.deleteKeyPair(first)
        provider.deleteKeyPair(first)
        assertEquals(KeyPairPresence.ABSENT, provider.hasKeyPair(first))
        assertArrayEquals(secondPublic, provider.getPublicKey(second))
        assertReason(DeviceKeyErrorReason.KEY_NOT_FOUND) { provider.getPublicKey(first) }
        assertReason(DeviceKeyErrorReason.KEY_NOT_FOUND) { provider.sign(first, byteArrayOf(1)) }
    }

    @Test fun replacesOnlyWhenExplicitlyRequested() {
        val alias = alias()
        provider.generateKeyPair(alias)
        val original = provider.getPublicKey(alias)
        provider.generateKeyPair(alias)
        assertFalse(original.contentEquals(provider.getPublicKey(alias)))
    }

    @Test fun rejectsWrongCurveAndForeignAliases() {
        val alias = alias()
        KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp384r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
        assertReason(DeviceKeyErrorReason.INVALID_KEY) { provider.hasKeyPair(alias) }
        assertReason(DeviceKeyErrorReason.INVALID_KEY) { provider.getPublicKey(alias) }
        assertReason(DeviceKeyErrorReason.INVALID_KEY) { provider.deleteKeyPair("secure_storage_aes_key") }
    }

    private fun assertReason(reason: DeviceKeyErrorReason, action: () -> Unit) {
        try {
            action()
            fail("Expected DeviceKeyException")
        } catch (e: DeviceKeyException) {
            assertEquals(reason, e.reason)
            assertNull(e.cause)
        }
    }
}
