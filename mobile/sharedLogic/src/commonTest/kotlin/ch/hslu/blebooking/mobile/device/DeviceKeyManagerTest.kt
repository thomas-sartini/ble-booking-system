package ch.hslu.blebooking.mobile.device

import ch.hslu.blebooking.mobile.model.error.DeviceKeyErrorReason
import ch.hslu.blebooking.mobile.model.error.DeviceKeyException
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest

class DeviceKeyManagerTest {
    @Test
    fun inspectsAndGeneratesPublicKeysWithoutRegistration() = runTest {
        val provider = FakeKeyProvider()
        val manager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
        assertNull(manager.getPublicKey(1))
        assertEquals(0, provider.generated)

        val key = manager.generateKeyPair(1)

        assertEquals(key, manager.getPublicKey(1))
        assertEquals(87, key.publicKeyB64u.length)
        assertEquals(22, key.dkid.length)
        assertNull(manager.getStoredIdentity(1))
        assertFailsWith<MobileCoreException> { manager.sign(1, byteArrayOf(1)) }
        assertEquals(1, provider.generated)
    }

    @Test
    fun savesMatchingIdentityAndSignsWithTheCorrectUsersKey() = runTest {
        val provider = FakeKeyProvider()
        val manager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
        val firstKey = manager.generateKeyPair(1)
        val first = manager.saveIdentity(1, 10, firstKey.dkid)
        val secondKey = manager.generateKeyPair(2)
        val second = manager.saveIdentity(2, 20, secondKey.dkid)
        val data = "payload".encodeToByteArray()

        assertContentEquals(provider.signature, manager.sign(1, data))
        assertEquals(first.keyAlias, provider.signedAlias)
        assertContentEquals(data, provider.signedData)
        manager.sign(2, data)
        assertEquals(second.keyAlias, provider.signedAlias)
        assertEquals(first, manager.getStoredIdentity(1))
        assertEquals(second, manager.getStoredIdentity(2))
    }

    @Test
    fun rejectsStaleRegistrationAndClearsMetadataWhenReplacingAKey() = runTest {
        val provider = FakeKeyProvider()
        val manager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
        val firstKey = manager.generateKeyPair(1)
        val first = manager.saveIdentity(1, 10, firstKey.dkid)
        val nextKey = manager.generateKeyPair(1)

        assertNotEquals(firstKey.dkid, nextKey.dkid)
        assertNull(manager.getStoredIdentity(1))
        assertEquals(listOf(first.keyAlias), provider.deleted)
        assertEquals(MobileCoreErrorCode.DEVICE_KEY_ERROR, assertFailsWith<MobileCoreException> {
            manager.saveIdentity(1, 10, firstKey.dkid)
        }.code)
        assertFailsWith<MobileCoreException> { manager.saveIdentity(1, 0, nextKey.dkid) }
        assertNull(manager.getStoredIdentity(1))
    }

    @Test
    fun invalidKeyIsRemovedWithoutAutomaticallyGeneratingAnother() = runTest {
        val provider = FakeKeyProvider()
        val manager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
        val key = manager.generateKeyPair(1)
        val identity = manager.saveIdentity(1, 10, key.dkid)
        provider.keys[identity.keyAlias] = byteArrayOf(4)

        assertNull(manager.getPublicKey(1))
        assertNull(manager.getStoredIdentity(1))
        assertEquals(listOf(identity.keyAlias), provider.deleted)
        assertEquals(1, provider.generated)
    }

    @Test
    fun providerFailureAndCancellationDoNotDeleteAUsableKey() = runTest {
        val provider = FakeKeyProvider()
        val manager = DeviceKeyManager(provider, DeviceIdentityStorage(MemorySecureStorage()))
        val key = manager.generateKeyPair(1)
        val failure = DeviceKeyException(DeviceKeyErrorReason.HARDWARE_UNAVAILABLE)
        provider.readFailure = failure
        assertSame(failure, assertFailsWith<MobileCoreException> { manager.getPublicKey(1) }.cause)
        val cancellation = CancellationException("cancelled")
        provider.readFailure = cancellation
        assertSame(cancellation, assertFailsWith<CancellationException> { manager.getPublicKey(1) })
        assertEquals(emptyList(), provider.deleted)
        provider.readFailure = null
        assertEquals(key, manager.getPublicKey(1))
    }
}
