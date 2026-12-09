package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import ch.hslu.blebooking.mobile.feature.terminal.MemorySecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class AuthManagerTest {
    private val api = FakeApiClient()
    private val storage = MemorySecureStorage()
    private val tokens = TokenManager(storage)
    private val auth = AuthManager(tokens, api)

    @Test
    fun loginStoresTokensAndClearsAuthCache() = runTest {
        auth.login("user@example.com", "secret")

        assertEquals("access", tokens.getAccessToken())
        assertEquals("refresh", tokens.getRefreshToken())
        assertEquals(1, api.authCacheClears)
        assertEquals("user@example.com", api.loginRequests.single().identifier)
    }

    @Test
    fun loginRejectsInvalidEmailWithoutCallingBackend() = runTest {
        listOf("", "   ", "not-an-email", "user@host").forEach { identifier ->
            val error = assertFailsWith<MobileCoreException> { auth.login(identifier, "secret") }
            assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, error.code)
        }
        assertTrue(api.loginRequests.isEmpty())
    }

    @Test
    fun loginMapsBackendFailuresAndKeepsNoTokens() = runTest {
        val cases = mapOf<ApiResult.Error, MobileCoreErrorCode>(
            ApiResult.HttpError(HttpStatusCode.Unauthorized, "Bad credentials") to MobileCoreErrorCode.UNAUTHORIZED,
            ApiResult.HttpError(HttpStatusCode.ServiceUnavailable, "Down") to MobileCoreErrorCode.SERVER_ERROR,
            ApiResult.NetworkError(RuntimeException("offline")) to MobileCoreErrorCode.NETWORK_ERROR,
            ApiResult.DecodingError(RuntimeException("bad json")) to MobileCoreErrorCode.UNKNOWN_ERROR
        )
        cases.forEach { (failure, code) ->
            api.loginResult = failure
            val error = assertFailsWith<MobileCoreException> { auth.login("user@example.com", "secret") }
            assertEquals(code, error.code)
        }
        assertNull(tokens.getAccessToken())
        assertNull(tokens.getRefreshToken())
    }

    @Test
    fun logoutSendsRefreshTokenAndClearsSession() = runTest {
        tokens.storeTokens("access", "refresh")

        auth.logout()

        assertEquals("refresh", api.logoutRequests.single().refreshToken)
        assertNull(tokens.getAccessToken())
        assertNull(tokens.getRefreshToken())
    }

    @Test
    fun logoutWithoutRefreshTokenOnlyClearsLocalState() = runTest {
        auth.logout()

        assertTrue(api.logoutRequests.isEmpty())
        assertEquals(1, api.authCacheClears)
    }

    @Test
    fun failedLogoutKeepsTheSession() = runTest {
        tokens.storeTokens("access", "refresh")
        api.logoutResult = ApiResult.NetworkError(RuntimeException("offline"))

        val error = assertFailsWith<MobileCoreException> { auth.logout() }

        assertEquals(MobileCoreErrorCode.NETWORK_ERROR, error.code)
        assertEquals("refresh", tokens.getRefreshToken())
    }
}
