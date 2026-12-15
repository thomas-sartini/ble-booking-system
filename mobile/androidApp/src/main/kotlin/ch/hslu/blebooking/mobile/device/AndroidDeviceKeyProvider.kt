package ch.hslu.blebooking.mobile.device

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.crypto.KeyPairPresence
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.feature.device.model.DeviceKeyException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec

/** User-scoped signing keys remain in Android Keystore across provider/app restarts. */
class AndroidDeviceKeyProvider(context: Context) : DeviceKeyProvider {
    private val strongBoxAvailable = context.applicationContext.packageManager
        .hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    override fun generateKeyPair(alias: String) = operation(alias, DeviceKeyErrorReason.KEY_GENERATION_FAILED) {
        // Replacement is explicitly requested by this method, never by reads or signing.
        try {
            generate(alias, strongBoxAvailable)
        } catch (_: StrongBoxUnavailableException) {
            generate(alias, false)
        }
        entry(store(), alias)
        Unit
    }

    override fun hasKeyPair(alias: String): KeyPairPresence =
        operation(alias, DeviceKeyErrorReason.HARDWARE_UNAVAILABLE) {
            val store = store()
            if (!store.containsAlias(alias)) return@operation KeyPairPresence.ABSENT
            entry(store, alias)
            KeyPairPresence.PRESENT
        }

    override fun getPublicKey(alias: String): ByteArray = operation(alias, DeviceKeyErrorReason.HARDWARE_UNAVAILABLE) {
        DeviceKeyFormats.publicKeySec1(entry(store(), alias).certificate.publicKey)
    }

    override fun sign(alias: String, data: ByteArray): ByteArray = operation(alias, DeviceKeyErrorReason.SIGNING_FAILED) {
        val key = entry(store(), alias).privateKey
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(data)
            sign()
        }
        DeviceKeyFormats.signatureRaw(signature)
    }

    override fun deleteKeyPair(alias: String) = operation(alias, DeviceKeyErrorReason.DELETION_FAILED) {
        store().deleteEntry(alias)
    }

    private fun generate(alias: String, strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(false)
            .setIsStrongBoxBacked(strongBox)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply {
            initialize(spec)
        }.generateKeyPair()
    }

    private fun store(): KeyStore = try {
        KeyStore.getInstance(KEYSTORE).apply { load(null) }
    } catch (_: Exception) {
        fail(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
    }

    private fun entry(store: KeyStore, alias: String): KeyStore.PrivateKeyEntry {
        val stored = store.getEntry(alias, null) ?: fail(DeviceKeyErrorReason.KEY_NOT_FOUND)
        val entry = stored as? KeyStore.PrivateKeyEntry ?: fail(DeviceKeyErrorReason.INVALID_KEY)
        if (entry.privateKey.algorithm != KeyProperties.KEY_ALGORITHM_EC) fail(DeviceKeyErrorReason.INVALID_KEY)
        val info = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
            .getKeySpec(entry.privateKey, KeyInfo::class.java)
        if (info.keySize != 256 || info.purposes != KeyProperties.PURPOSE_SIGN ||
            !info.digests.contentEquals(arrayOf(KeyProperties.DIGEST_SHA256)) ||
            info.isUserAuthenticationRequired
        ) fail(DeviceKeyErrorReason.INVALID_KEY)
        // Inspect the actual security level, without assuming every Keystore key is hardware-backed.
        // Software-backed Android Keystore remains supported when secure hardware is unavailable.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (info.securityLevel !in setOf(KeyProperties.SECURITY_LEVEL_SOFTWARE,
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, KeyProperties.SECURITY_LEVEL_STRONGBOX)) {
                fail(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
            }
        }
        try {
            DeviceKeyFormats.publicKeySec1(entry.certificate.publicKey)
        } catch (_: Exception) {
            fail(DeviceKeyErrorReason.INVALID_KEY)
        }
        return entry
    }

    private fun <T> operation(alias: String, failure: DeviceKeyErrorReason, block: () -> T): T =
        synchronized(lock) {
            if (!alias.startsWith(DeviceKeyProvider.KEY_ALIAS_PREFIX) ||
                alias.removePrefix(DeviceKeyProvider.KEY_ALIAS_PREFIX).toLongOrNull()?.let { it > 0 } != true
            ) fail(DeviceKeyErrorReason.INVALID_KEY)
            try {
                block()
            } catch (e: DeviceKeyException) {
                throw e
            } catch (_: KeyPermanentlyInvalidatedException) {
                fail(DeviceKeyErrorReason.INVALID_KEY)
            } catch (_: UnrecoverableKeyException) {
                // Retrieval failures can be temporary. Do not make the shared manager delete the key.
                fail(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
            } catch (_: KeyStoreException) {
                fail(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
            } catch (_: ProviderException) {
                fail(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
            } catch (_: Exception) {
                // Do not attach platform exception messages/causes: these can contain aliases or data.
                fail(failure)
            }
        }

    private fun fail(reason: DeviceKeyErrorReason): Nothing =
        throw DeviceKeyException(reason, "Device key operation failed: ${reason.name}")

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        val lock = Any()
    }
}
