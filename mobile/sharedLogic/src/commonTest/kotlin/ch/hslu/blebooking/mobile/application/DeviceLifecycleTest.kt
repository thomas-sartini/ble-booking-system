package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.communication.dto.model.DeviceDto
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.crypto.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.device.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.device.DeviceKeyManager
import ch.hslu.blebooking.mobile.device.FakeKeyProvider
import ch.hslu.blebooking.mobile.device.MemorySecureStorage
import ch.hslu.blebooking.mobile.model.error.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.model.error.DeviceKeyException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.token.TokenManager
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest

class DeviceLifecycleTest {
    @Test
    fun registersAndReusesIdentityAcrossManagerRecreationAndLogout() = runTest {
        val fixture = Fixture()
        val identity = fixture.service().ensureDeviceIdentity(1)
        fixture.devices(fixture.device(1))

        val tokens = TokenManager(fixture.storage)
        tokens.storeTokens("access", "refresh")
        tokens.clearTokens()

        assertEquals(identity, fixture.manager().getStoredIdentity(1))
        assertEquals(identity, fixture.service().ensureDeviceIdentity(1))
        assertEquals(1, fixture.provider.generated)
        verifySuspend(VerifyMode.exactly(1)) { fixture.api.registerDevice(any()) }
    }

    @Test
    fun replacesRevokedOrMissingRegistration() = runTest {
        for (revoked in listOf(true, false)) {
            val fixture = Fixture()
            val original = fixture.service().ensureDeviceIdentity(1)
            fixture.devices(*if (revoked) {
                arrayOf(fixture.device(1).copy(revokedAt = "2026-12-01T12:00:00Z"))
            } else {
                emptyArray()
            })
            fixture.registration(fixture.device(2))

            val replacement = fixture.service().ensureDeviceIdentity(1)

            assertNotEquals(original.dkid, replacement.dkid)
            assertEquals(replacement, fixture.manager().getStoredIdentity(1))
            assertEquals(listOf(DeviceKeyProvider.aliasForUser(1)), fixture.provider.deleted)
            assertEquals(2, fixture.provider.generated)
        }
    }

    @Test
    fun retriesFailedRegistrationWithTheSameKey() = runTest {
        val fixture = Fixture()
        everySuspend { fixture.api.registerDevice(any()) } returns
            ApiResult.NetworkError(IllegalStateException("offline"))

        val error = assertFailsWith<MobileCoreException> {
            fixture.service().ensureDeviceIdentity(1)
        }
        assertEquals(MobileCoreErrorCode.NETWORK_ERROR, error.code)
        assertNull(fixture.manager().getStoredIdentity(1))

        fixture.registration(fixture.device(1))
        fixture.service().ensureDeviceIdentity(1)

        assertEquals(1, fixture.provider.generated)
        assertEquals(emptyList(), fixture.provider.deleted)
    }

    @Test
    fun isolatesUsersAndSignsWithTheirOwnAlias() = runTest {
        val fixture = Fixture()
        val manager = fixture.manager()
        val first = fixture.service().ensureDeviceIdentity(1)
        fixture.registration(fixture.device(2))
        val second = fixture.service().ensureDeviceIdentity(2)

        assertNotEquals(first.keyAlias, second.keyAlias)
        assertNotEquals(first.dkid, second.dkid)
        assertEquals(first, manager.getStoredIdentity(1))
        assertEquals(second, manager.getStoredIdentity(2))
        val payload = "payload".encodeToByteArray()
        assertContentEquals(fixture.provider.signature, manager.sign(1, payload))
        assertEquals(first.keyAlias, fixture.provider.signedAlias)
        assertContentEquals(payload, fixture.provider.signedData)
        manager.sign(2, payload)
        assertEquals(second.keyAlias, fixture.provider.signedAlias)
    }

    @Test
    fun missingKeyClearsStoredIdentityAndCanBeRegisteredAgain() = runTest {
        val fixture = Fixture()
        val original = fixture.service().ensureDeviceIdentity(1)
        fixture.provider.keys.clear()

        assertNull(fixture.manager().getStoredIdentity(1))
        fixture.registration(fixture.device(2))
        val replacement = fixture.service().ensureDeviceIdentity(1)
        assertNotEquals(original.dkid, replacement.dkid)
    }

    @Test
    fun temporaryProviderFailuresPreserveKeysAndMetadata() = runTest {
        val failures = listOf(
            DeviceKeyException(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE),
            DeviceKeyException(DeviceKeyErrorReason.UNKNOWN),
            IllegalStateException("temporarily unavailable")
        )
        for (failure in failures) {
            val fixture = Fixture()
            val identity = fixture.service().ensureDeviceIdentity(1)
            fixture.provider.readFailure = failure

            val error = assertFailsWith<MobileCoreException> {
                fixture.service().ensureDeviceIdentity(1)
            }

            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, error.code)
            assertSame(failure, error.cause)
            assertEquals(emptyList(), fixture.provider.deleted)
            assertEquals(1, fixture.provider.generated)
            fixture.provider.readFailure = null
            assertEquals(identity, fixture.manager().getStoredIdentity(1))
        }
    }

    @Test
    fun providerCancellationIsPropagatedWithoutDeletingKeys() = runTest {
        val fixture = Fixture()
        fixture.service().ensureDeviceIdentity(1)
        val cancellation = CancellationException("cancelled")
        fixture.provider.readFailure = cancellation

        assertSame(cancellation, assertFailsWith<CancellationException> {
            fixture.service().ensureDeviceIdentity(1)
        })
        assertEquals(emptyList(), fixture.provider.deleted)
    }

    @Test
    fun rejectsSigningWithoutIdentityOrWithWrongSignatureSize() = runTest {
        val fixture = Fixture()
        assertFailsWith<MobileCoreException> {
            fixture.manager().sign(1, byteArrayOf(1))
        }
        fixture.service().ensureDeviceIdentity(1)
        fixture.provider.signature = ByteArray(63)
        val error = assertFailsWith<MobileCoreException> {
            fixture.manager().sign(1, byteArrayOf(1))
        }
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, error.code)
    }

    @Test
    fun rejectsMismatchedRevokedOrInvalidRegistrationResponses() = runTest {
        val fixture = Fixture()
        for (response in listOf(
            fixture.device(2),
            fixture.device(1).copy(revokedAt = "2026-12-01T12:00:00Z")
        )) {
            fixture.registration(response)
            assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
                fixture.service().ensureDeviceIdentity(1)
            }.code)
            assertNull(fixture.manager().getStoredIdentity(1))
        }
        assertEquals(1, fixture.provider.generated)
    }

    @Test
    fun replacedLocalKeyCannotSignWithStaleRegistration() = runTest {
        val fixture = Fixture()
        val identity = fixture.service().ensureDeviceIdentity(1)
        fixture.provider.generateKeyPair(identity.keyAlias)

        assertFailsWith<MobileCoreException> { fixture.manager().sign(1, byteArrayOf(1)) }
        assertNull(fixture.provider.signedAlias)
        assertNull(fixture.manager().getStoredIdentity(1))
        fixture.registration(fixture.device(2))
        val replacement = fixture.service().ensureDeviceIdentity(1)
        assertNotEquals(identity.dkid, replacement.dkid)
        assertEquals(2, fixture.provider.generated)
    }

    @Test
    fun malformedKeyIsReplacedButBackendFailureDoesNotDeleteIt() = runTest {
        val fixture = Fixture()
        val identity = fixture.service().ensureDeviceIdentity(1)
        fixture.provider.keys[identity.keyAlias] = byteArrayOf(4)
        everySuspend { fixture.api.getDevices() } returns ApiResult.NetworkError(IllegalStateException("offline"))
        assertFailsWith<MobileCoreException> { fixture.service().ensureDeviceIdentity(1) }
        assertEquals(emptyList(), fixture.provider.deleted)

        fixture.devices()
        fixture.registration(fixture.device(2))
        val replacement = fixture.service().ensureDeviceIdentity(1)
        assertNotEquals(identity.dkid, replacement.dkid)
        assertEquals(listOf(identity.keyAlias), fixture.provider.deleted)
    }

    @Test
    fun providerGenerationDeletionAndSigningErrorsAreMappedWithoutLosingMetadata() = runTest {
        val fixture = Fixture()
        fixture.provider.generationFailure = DeviceKeyException(DeviceKeyErrorReason.KEY_GENERATION_FAILED)
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
            fixture.service().ensureDeviceIdentity(1)
        }.code)
        assertNull(fixture.manager().getStoredIdentity(1))

        fixture.provider.generationFailure = null
        val identity = fixture.service().ensureDeviceIdentity(1)
        fixture.provider.signingFailure = DeviceKeyException(DeviceKeyErrorReason.SIGNING_FAILED)
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
            fixture.manager().sign(1, byteArrayOf(1))
        }.code)
        fixture.provider.deletionFailure = DeviceKeyException(DeviceKeyErrorReason.DELETION_FAILED)
        fixture.devices(fixture.device(1).copy(revokedAt = "2026-12-01T12:00:00Z"))
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
            fixture.service().ensureDeviceIdentity(1)
        }.code)
        assertEquals(identity, fixture.manager().getStoredIdentity(1))
        assertEquals(1, fixture.provider.generated)
    }

    @Test
    fun recoversRegistrationAfterMetadataWriteFailureWithoutCreatingAnotherKey() = runTest {
        val fixture = Fixture()
        fixture.storage.writeFailure = IllegalStateException("storage unavailable")
        assertEquals(MobileCoreErrorCode.STORAGE_ERROR, assertFailsWith<MobileCoreException> {
            fixture.service().ensureDeviceIdentity(1)
        }.code)
        fixture.storage.writeFailure = null
        fixture.devices(fixture.device(1))

        val identity = fixture.service().ensureDeviceIdentity(1)

        assertEquals(identity, fixture.manager().getStoredIdentity(1))
        assertEquals(1, fixture.provider.generated)
        verifySuspend(VerifyMode.exactly(1)) { fixture.api.registerDevice(any()) }
    }

    @Test
    fun backendConflictIsPropagatedWithoutPersistingIdentity() = runTest {
        val fixture = Fixture()
        everySuspend { fixture.api.registerDevice(any()) } returns
            ApiResult.HttpError(HttpStatusCode.Conflict, "Key belongs to another user", "DEVICE_EXISTS")

        assertEquals(MobileCoreErrorCode.DEVICE_EXISTS, assertFailsWith<MobileCoreException> {
            fixture.service().ensureDeviceIdentity(1)
        }.code)
        assertNull(fixture.manager().getStoredIdentity(1))
    }

    private class Fixture {
        val api = mock<ApiClient>()
        val provider = FakeKeyProvider()
        val storage = MemorySecureStorage()

        init {
            devices()
            registration(device(1))
        }

        fun manager() = DeviceKeyManager(provider, DeviceIdentityStorage(storage))

        fun service() = DeviceService(api, manager(), "Phone")

        fun devices(vararg devices: DeviceDto) {
            everySuspend { api.getDevices() } returns ApiResult.Success(HttpStatusCode.OK, devices.toList())
        }

        fun registration(device: DeviceDto) {
            everySuspend { api.registerDevice(any()) } returns ApiResult.Success(HttpStatusCode.Created, device)
        }

        fun device(number: Int) = DeviceDto(
            id = number.toLong(),
            keyId = DeviceKeyEncoding.computeDkid(FakeKeyProvider.publicKey(number)),
            name = "Phone",
            createdAt = "2026-12-01T10:00:00Z",
            revokedAt = null
        )
    }

}
