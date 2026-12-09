package ch.hslu.blebooking.mobile.api.storage

/**
 * Platform-independent abstraction for secure, persistent storage.
 *
 * Implemented natively by each platform (e.g. EncryptedSharedPreferences /
 * Keystore on Android, Keychain Services on iOS).
 *
 * Persists refresh tokens and the core's durable recovery data. Short-lived access
 * tokens stay in memory.
 *
 * Implementations should throw a runtime exception if an unrecoverable hardware or
 * OS security service failure occurs during read/write operations.
 */
interface SecureStorage {

    /**
     * Securely persists a key-value pair.
     * Overwrites any existing value associated with the specified [key].
     *
     * @param key Unique identifier for the stored entry.
     * @param value The sensitive string data to persist securely.
     */
    @Throws(Exception::class)
    fun save(key: String, value: String)

    /**
     * Retrieves the securely stored value associated with the specified [key].
     *
     * @param key Unique identifier for the stored entry.
     * @return The stored value, or null if no value exists for the key.
     */
    @Throws(Exception::class)
    fun get(key: String): String?

    /**
     * Removes the entry associated with the specified [key] from secure storage.
     * Does nothing if the key does not exist.
     *
     * @param key Unique identifier for the entry to delete.
     */
    @Throws(Exception::class)
    fun remove(key: String)
}
