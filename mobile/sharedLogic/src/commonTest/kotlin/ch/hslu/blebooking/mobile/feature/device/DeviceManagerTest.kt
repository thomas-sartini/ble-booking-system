package ch.hslu.blebooking.mobile.feature.device

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.crypto.KeyPairPresence
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.feature.device.identity.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyManager
import ch.hslu.blebooking.mobile.feature.session.FakeApiClient
import ch.hslu.blebooking.mobile.feature.session.device
import ch.hslu.blebooking.mobile.feature.terminal.FakeKeyProvider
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

class DeviceManagerTest {
    private val userId = 1L
    private val api = FakeApiClient()
    private val provider = NumberedKeyProvider()
    private val keyManager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
    private val devices = DeviceManager(api, keyManager, "Phone")

    private fun dkid(keyNumber: Int) = DeviceKeyEncoding.computeDkid(FakeKeyProvider.publicKey(keyNumber))

    private fun backendHas(vararg registered: ch.hslu.blebooking.mobile.communication.networking.dto.entity.DeviceDto) {
        api.devicesResult = ApiResult.Success(HttpStatusCode.OK, registered.toList())
    }

    private fun assertCode(code: MobileCoreErrorCode, block: suspend () -> Unit) = runTest {
        assertEquals(code, assertFailsWith<MobileCoreException> { block() }.code)
    }

    @Test
    fun firstUseGeneratesAndRegistersAKey() = runTest {
        val identity = devices.ensureDeviceIdentity(userId)

        assertEquals(dkid(1), identity.dkid)
        assertEquals(1, api.registerRequests.size)
        assertEquals("Phone", api.registerRequests.single().name)
        assertEquals(identity, devices.requireRegisteredIdentity(userId))
    }

    @Test
    fun reusesAnActiveRegistrationWithoutRegisteringAgain() = runTest {
        keyManager.generateKeyPair(userId)
        backendHas(device(7, dkid(1)))

        val identity = devices.ensureDeviceIdentity(userId)

        assertEquals(7, identity.deviceId)
        assertTrue(api.registerRequests.isEmpty())
        assertEquals(1, provider.generated)
    }

    @Test
    fun replacesTheKeyWhenItsRegistrationWasRevoked() = runTest {
        keyManager.generateKeyPair(userId)
        backendHas(device(7, dkid(1), revokedAt = "2026-02-01T10:00:00Z"))

        val identity = devices.ensureDeviceIdentity(userId)

        assertEquals(dkid(2), identity.dkid)
        assertEquals(2, provider.generated)
        assertEquals(1, api.registerRequests.size)
    }

    @Test
    fun replacesAPreviouslyRegisteredKeyMissingFromTheBackend() = runTest {
        val key = keyManager.generateKeyPair(userId)
        keyManager.saveIdentity(userId, 7, key.dkid)

        val identity = devices.ensureDeviceIdentity(userId)

        assertEquals(dkid(2), identity.dkid)
    }

    @Test
    fun reusesAnUnregisteredLocalKeyAfterAFailedRegistration() = runTest {
        keyManager.generateKeyPair(userId)

        val identity = devices.ensureDeviceIdentity(userId)

        assertEquals(dkid(1), identity.dkid)
        assertEquals(1, provider.generated)
    }

    @Test
    fun failsWhenTheNewRegistrationIsAlreadyRevoked() = assertCode(MobileCoreErrorCode.DEVICE_KEY_ERROR) {
        api.registerResult = ApiResult.Success(HttpStatusCode.Created, device(9, dkid(1), "2026-02-01T10:00:00Z"))
        devices.ensureDeviceIdentity(userId)
    }

    @Test
    fun requireRegisteredIdentityFailsWithoutIdentity() = assertCode(MobileCoreErrorCode.DEVICE_KEY_ERROR) {
        devices.requireRegisteredIdentity(userId)
    }

    @Test
    fun registerDeviceTrimsTheNameAndValidatesInput() = runTest {
        val validKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(1))

        devices.registerDevice("  My phone  ", validKey)
        assertEquals("My phone", api.registerRequests.single().name)

        listOf("   " to validKey, "x".repeat(65) to validKey, "Phone" to "too-short", "Phone" to "+".repeat(87))
            .forEach { (name, key) ->
                val error = assertFailsWith<MobileCoreException> { devices.registerDevice(name, key) }
                assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, error.code)
            }
        assertEquals(1, api.registerRequests.size)
    }

    @Test
    fun mapsBackendErrorsToCoreErrors() = runTest {
        val validKey = DeviceKeyEncoding.encodeBase64UrlNoPadding(FakeKeyProvider.publicKey(1))
        val cases = mapOf<ApiResult.Error, MobileCoreErrorCode>(
            ApiResult.HttpError(HttpStatusCode.Conflict, "taken", "DEVICE_EXISTS") to MobileCoreErrorCode.DEVICE_EXISTS,
            ApiResult.HttpError(HttpStatusCode.BadRequest, "bad", "VALIDATION_ERROR") to MobileCoreErrorCode.VALIDATION_ERROR,
            ApiResult.HttpError(HttpStatusCode.BadGateway, "") to MobileCoreErrorCode.SERVER_ERROR,
            ApiResult.NetworkError(RuntimeException("offline")) to MobileCoreErrorCode.NETWORK_ERROR
        )
        cases.forEach { (failure, code) ->
            api.registerResult = failure
            assertEquals(code, assertFailsWith<MobileCoreException> { devices.registerDevice("Phone", validKey) }.code)
        }
    }

    @Test
    fun rejectsMalformedBackendDevices() = assertCode(MobileCoreErrorCode.UNKNOWN_ERROR) {
        backendHas(device(0, dkid(1)))
        devices.getDevices()
    }

    @Test
    fun signsOnlyAfterTheIdentityIsSaved() = runTest {
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR,
            assertFailsWith<MobileCoreException> { devices.sign(userId, byteArrayOf(1)) }.code)

        devices.ensureDeviceIdentity(userId)

        assertEquals(64, devices.sign(userId, byteArrayOf(1)).size)
        assertNull(keyManager.getStoredIdentity(2))
    }

    /** Every generated key differs, so tests can tell a replaced key from a reused one. */
    private class NumberedKeyProvider : DeviceKeyProvider {
        private val keys = mutableMapOf<String, ByteArray>()
        var generated = 0
        override fun generateKeyPair(alias: String) { keys[alias] = FakeKeyProvider.publicKey(++generated) }
        override fun hasKeyPair(alias: String) =
            if (keys.containsKey(alias)) KeyPairPresence.PRESENT else KeyPairPresence.ABSENT
        override fun getPublicKey(alias: String): ByteArray = keys.getValue(alias).copyOf()
        override fun sign(alias: String, data: ByteArray) = ByteArray(64)
        override fun deleteKeyPair(alias: String) { keys.remove(alias) }
    }
}
