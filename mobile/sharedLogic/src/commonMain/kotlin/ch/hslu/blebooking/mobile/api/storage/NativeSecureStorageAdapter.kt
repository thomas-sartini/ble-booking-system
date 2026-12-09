package ch.hslu.blebooking.mobile.api.storage

import ch.hslu.blebooking.mobile.api.storage.NativeStorageDelegate
import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.api.storage.NativeStorageResult

class NativeSecureStorageAdapter(
    private val delegate: NativeStorageDelegate
) : SecureStorage {

    override fun save(key: String, value: String) {
        checkResult(delegate.save(key, value))
    }

    override fun get(key: String): String? {
        return checkResult(delegate.get(key))
    }

    override fun remove(key: String) {
        checkResult(delegate.remove(key))
    }

    private fun checkResult(result: NativeStorageResult): String? {
        result.errorMessage?.let { message ->
            throw IllegalStateException(message)
        }
        return result.value
    }
}
