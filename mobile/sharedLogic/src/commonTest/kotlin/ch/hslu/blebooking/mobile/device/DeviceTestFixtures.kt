package ch.hslu.blebooking.mobile.device

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.application.DeviceService
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.model.error.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.model.error.DeviceKeyException

internal fun deviceServiceForTest(api: ApiClient) = DeviceService(
    api,
    DeviceKeyManager(FakeKeyProvider(), DeviceIdentityStorage(MemorySecureStorage())),
    "Phone"
)

internal class MemorySecureStorage : SecureStorage {
    val entries = mutableMapOf<String, String>()
    var readFailure: Exception? = null
    var writeFailure: Exception? = null
    var removeFailure: Exception? = null

    override fun get(key: String): String? {
        readFailure?.let { throw it }
        return entries[key]
    }

    override fun save(key: String, value: String) {
        writeFailure?.let { throw it }
        entries[key] = value
    }

    override fun remove(key: String) {
        removeFailure?.let { throw it }
        entries.remove(key)
    }
}

internal class FakeKeyProvider : DeviceKeyProvider {
    val keys = mutableMapOf<String, ByteArray>()
    val deleted = mutableListOf<String>()
    var generated = 0
    var readFailure: Exception? = null
    var generationFailure: Exception? = null
    var deletionFailure: Exception? = null
    var signingFailure: Exception? = null
    var signedAlias: String? = null
    var signedData: ByteArray? = null
    var signature = ByteArray(64).apply { this[31] = 1; this[63] = 1 }

    override fun generateKeyPair(alias: String) {
        generationFailure?.let { throw it }
        keys[alias] = publicKey(++generated)
    }

    override fun hasKeyPair(alias: String) = keys.containsKey(alias)

    override fun getPublicKey(alias: String): ByteArray {
        readFailure?.let { throw it }
        return keys[alias]?.copyOf() ?: throw DeviceKeyException(DeviceKeyErrorReason.KEY_NOT_FOUND)
    }

    override fun sign(alias: String, data: ByteArray): ByteArray {
        signingFailure?.let { throw it }
        if (!hasKeyPair(alias)) throw DeviceKeyException(DeviceKeyErrorReason.KEY_NOT_FOUND)
        signedAlias = alias
        signedData = data.copyOf()
        return signature.copyOf()
    }

    override fun deleteKeyPair(alias: String) {
        deletionFailure?.let { throw it }
        deleted.add(alias)
        keys.remove(alias)
    }

    companion object {
        // Tests exercise the byte-format contract, not native cryptography.
        fun publicKey(number: Int) = ByteArray(65).apply {
            this[0] = 4
            this[1] = number.toByte()
            this[33] = 1
        }
    }
}
