package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import ch.hslu.blebooking.mobile.feature.terminal.MemorySecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TokenManagerTest {
    private val storage = MemorySecureStorage()

    @Test
    fun accessTokenStaysInMemoryAndRefreshTokenIsPersisted() {
        val tokens = TokenManager(storage)

        tokens.storeTokens("access", "refresh")

        assertEquals("access", tokens.getAccessToken())
        assertEquals("refresh", tokens.getRefreshToken())
        assertEquals(setOf("refreshToken"), storage.entries.keys)
        assertEquals("refresh", storage.entries["refreshToken"])
    }

    @Test
    fun newInstanceRestoresRefreshTokenButNotAccessToken() {
        TokenManager(storage).storeTokens("access", "refresh")

        val restarted = TokenManager(storage)

        assertNull(restarted.getAccessToken())
        assertEquals("refresh", restarted.getRefreshToken())
    }

    @Test
    fun clearTokensRemovesBothTokens() {
        val tokens = TokenManager(storage).also { it.storeTokens("access", "refresh") }

        tokens.clearTokens()

        assertNull(tokens.getAccessToken())
        assertNull(tokens.getRefreshToken())
    }

    @Test
    fun storageFailuresAreReportedAsStorageErrors() {
        val tokens = TokenManager(FailingStorage)

        listOf<() -> Unit>(
            { tokens.getRefreshToken() },
            { tokens.storeTokens("access", "refresh") },
            { tokens.clearTokens() }
        ).forEach { operation ->
            val error = assertFailsWith<MobileCoreException> { operation() }
            assertEquals(MobileCoreErrorCode.STORAGE_ERROR, error.code)
        }
    }

    private object FailingStorage : SecureStorage {
        override fun get(key: String): String? = throw IllegalStateException("keystore unavailable")
        override fun save(key: String, value: String) = throw IllegalStateException("keystore unavailable")
        override fun remove(key: String) = throw IllegalStateException("keystore unavailable")
    }
}
