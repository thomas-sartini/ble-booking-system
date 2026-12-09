package ch.hslu.blebooking.mobile.feature.terminal.pending

import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException

/** A comma-separated list of ids kept under one storage key. */
internal class StorageIndex(
    private val storage: SecureStorage,
    private val key: String,
    private val readFailure: String
) {
    fun list(): List<String> = try {
        storage.get(key)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
    } catch (e: Exception) {
        throw MobileCoreException(MobileCoreErrorCode.STORAGE_ERROR, readFailure, e)
    }

    fun add(value: String) {
        val entries = list()
        if (value !in entries) storage.save(key, (entries + value).joinToString(","))
    }

    fun remove(value: String) {
        storage.save(key, list().filterNot { it == value }.joinToString(","))
    }
}
