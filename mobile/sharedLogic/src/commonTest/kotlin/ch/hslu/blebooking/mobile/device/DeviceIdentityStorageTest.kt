package ch.hslu.blebooking.mobile.device

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.model.DeviceIdentity
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class DeviceIdentityStorageTest {
    private val identity = DeviceIdentity(
        userId = 1,
        deviceId = 12,
        dkid = "6eKELOPC1xF8xKNJWprDIQ",
        keyAlias = DeviceKeyProvider.aliasForUser(1)
    )

    @Test
    fun storesOnlyMetadataAndKeepsUserEntriesIsolated() {
        val secureStorage = MemorySecureStorage()
        val storage = DeviceIdentityStorage(secureStorage)
        val other = identity.copy(userId = 2, deviceId = 13, keyAlias = DeviceKeyProvider.aliasForUser(2))
        storage.save(identity)
        storage.save(other)
        assertEquals(identity, storage.get(1))
        assertEquals(other, storage.get(2))
        assertEquals(
            """{"deviceId":12,"dkid":"6eKELOPC1xF8xKNJWprDIQ","keyAlias":"blebk_device_1"}""",
            secureStorage.entries["device_identity_1"]
        )
        storage.clear(1)
        assertNull(storage.get(1))
        assertEquals(other, storage.get(2))
    }

    @Test
    fun corruptOrCrossUserMetadataIsNotReused() {
        val secureStorage = MemorySecureStorage()
        val storage = DeviceIdentityStorage(secureStorage)
        for (raw in listOf(
            "not json", "{}",
            """{"deviceId":0,"dkid":"${identity.dkid}","keyAlias":"blebk_device_1"}""",
            """{"deviceId":12,"dkid":"bad","keyAlias":"blebk_device_1"}""",
            """{"deviceId":12,"dkid":"${identity.dkid}","keyAlias":"blebk_device_2"}"""
        )) {
            secureStorage.entries["device_identity_1"] = raw
            assertNull(storage.get(1))
        }
    }

    @Test
    fun storageFailuresAreMappedAndCancellationIsPreserved() {
        val secureStorage = MemorySecureStorage()
        val storage = DeviceIdentityStorage(secureStorage)
        val failure = IllegalStateException("unavailable")
        secureStorage.readFailure = failure
        secureStorage.writeFailure = failure
        secureStorage.removeFailure = failure
        val operations: List<() -> Unit> = listOf(
            { storage.get(1) }, { storage.save(identity) }, { storage.clear(1) }
        )
        operations.forEach { operation ->
            val error = assertFailsWith<MobileCoreException> { operation() }
            assertEquals(MobileCoreErrorCode.STORAGE_ERROR, error.code)
            assertSame(failure, error.cause)
        }
        val cancellation = CancellationException("cancelled")
        secureStorage.readFailure = cancellation
        secureStorage.writeFailure = cancellation
        secureStorage.removeFailure = cancellation
        operations.forEach { operation ->
            assertSame(cancellation, assertFailsWith<CancellationException> { operation() })
        }
    }
}
