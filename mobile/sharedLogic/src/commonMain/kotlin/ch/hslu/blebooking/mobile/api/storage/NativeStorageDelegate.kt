package ch.hslu.blebooking.mobile.api.storage

import ch.hslu.blebooking.mobile.api.storage.NativeStorageResult
import ch.hslu.blebooking.mobile.api.storage.NativeSecureStorageAdapter

/**
 * Storage operations implemented in Swift for iOS.
 * [NativeSecureStorageAdapter] calls this delegate and exposes it to the core as [SecureStorage].
 * Each operation returns a value or an error through [NativeStorageResult].
 */
interface NativeStorageDelegate {
    /** Persists [value] under [key], replacing any previous value; reports errors in the result. */
    fun save(key: String, value: String): NativeStorageResult

    /** Reads [key]; a successful result with a null value means the entry is absent. */
    fun get(key: String): NativeStorageResult

    /** Deletes [key] if present; reports native storage failures in the result. */
    fun remove(key: String): NativeStorageResult
}
