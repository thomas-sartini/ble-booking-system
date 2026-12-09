package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.feature.device.DeviceManager
import ch.hslu.blebooking.mobile.feature.device.identity.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyManager
import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.session.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import ch.hslu.blebooking.mobile.feature.terminal.FakeKeyProvider
import ch.hslu.blebooking.mobile.feature.terminal.MemorySecureStorage
import ch.hslu.blebooking.mobile.feature.user.UserService
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class SessionServiceTest {
    private val api = FakeApiClient()
    private val storage = MemorySecureStorage()
    private val tokens = TokenManager(storage)
    private val keyManager = DeviceKeyManager(FakeKeyProvider(), DeviceIdentityStorage(storage))
    private val devices = DeviceManager(api, keyManager, "Phone")
    private val session = SessionService(tokens, AuthManager(tokens, api), UserService(api), devices)

    private fun failProfileWith(failure: ApiResult.Error) { api.profileResult = failure }

    @Test
    fun loginStoresTokensAndPreparesTheDeviceIdentity() = runTest {
        session.login("user@example.com", "secret")

        assertEquals("access", tokens.getAccessToken())
        assertEquals(1, api.registerRequests.size)
        assertEquals(1, devices.requireRegisteredIdentity(1).userId)
    }

    @Test
    fun loginFailsWhenTheProfileHasNoUserId() = runTest {
        api.profileResult = ApiResult.Success(HttpStatusCode.OK, profile(id = null))

        val error = assertFailsWith<MobileCoreException> { session.login("user@example.com", "secret") }

        assertEquals(MobileCoreErrorCode.UNKNOWN_ERROR, error.code)
    }

    @Test
    fun logoutKeepsTheDeviceIdentity() = runTest {
        session.login("user@example.com", "secret")

        session.logout()

        assertNull(tokens.getAccessToken())
        assertEquals(1, devices.requireRegisteredIdentity(1).userId)
    }

    @Test
    fun restoreWithoutRefreshTokenIsUnauthenticated() = runTest {
        assertEquals(SessionRestoreResult.Unauthenticated, session.restoreSession())
    }

    @Test
    fun restoreWithStoredTokenReturnsTheProfile() = runTest {
        tokens.storeTokens("access", "refresh")

        val result = assertIs<SessionRestoreResult.Authenticated>(session.restoreSession())

        assertEquals("user@example.com", result.profile.email)
        assertEquals(1, api.registerRequests.size)
    }

    @Test
    fun restoreClearsTheSessionWhenTheBackendRejectsIt() = runTest {
        tokens.storeTokens("access", "refresh")
        failProfileWith(ApiResult.HttpError(HttpStatusCode.Unauthorized, "Expired"))

        assertEquals(SessionRestoreResult.Unauthenticated, session.restoreSession())
        assertNull(tokens.getRefreshToken())
    }

    @Test
    fun restoreKeepsTheSessionOnTemporaryFailures() = runTest {
        tokens.storeTokens("access", "refresh")
        failProfileWith(ApiResult.NetworkError(RuntimeException("offline")))

        val result = assertIs<SessionRestoreResult.Failed>(session.restoreSession())

        assertEquals(MobileCoreErrorCode.NETWORK_ERROR, result.error.code)
        assertEquals("refresh", tokens.getRefreshToken())
    }

    @Test
    fun withRegisteredDeviceRequiresAnAuthenticatedSession() = runTest {
        val error = assertFailsWith<MobileCoreException> { session.withRegisteredDevice { it } }

        assertEquals(MobileCoreErrorCode.UNAUTHORIZED, error.code)
    }

    @Test
    fun withRegisteredDeviceProvidesTheCurrentIdentity() = runTest {
        session.login("user@example.com", "secret")

        val identity = session.withRegisteredDevice { it }

        assertEquals(1, identity.userId)
        assertEquals(64, session.signDeviceProof(identity, byteArrayOf(1)).size)
    }
}
