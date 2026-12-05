package ch.hslu.blebooking.mobile.device

import ch.hslu.blebooking.mobile.api.main.MobileCoreFactory
import ch.hslu.blebooking.mobile.communication.dto.model.DeviceDto
import ch.hslu.blebooking.mobile.crypto.DeviceKeyEncoding
import ch.hslu.blebooking.mobile.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DeviceIdentityCoreTest {
    @Test
    fun loginAndRestorePrepareIdentityWithoutNativeOrchestration() = runTest {
        val storage = MemorySecureStorage()
        val identities = DeviceIdentityStorage(storage)
        val provider = FakeKeyProvider()
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(storage, provider, "  Phone  ", backend.engine)
            core.login("alice@example.com", "password")
            val first = assertNotNull(identities.get(1))
            assertEquals("Phone", backend.devices.getValue(1).single().name)
            assertTrue(provider.hasKeyPair(first.keyAlias))

            core.logout()
            assertNull(storage.get("refreshToken"))
            assertEquals(first, identities.get(1))
            assertTrue(provider.hasKeyPair(first.keyAlias))
            assertIs<SessionRestoreResult.Unauthenticated>(core.restoreSession())

            core.login("bob@example.com", "password")
            val second = assertNotNull(identities.get(2))
            assertNotEquals(first.keyAlias, second.keyAlias)
            assertNotEquals(first.dkid, second.dkid)
            assertEquals(first, identities.get(1))

            core.logout()
            core.login("alice@example.com", "password")
            assertEquals(first, identities.get(1))
            val restored = MobileCoreFactory.create(storage, provider, "Phone", backend.engine)
            assertIs<SessionRestoreResult.Authenticated>(restored.restoreSession())
            assertEquals(first, identities.get(1))
            assertEquals(2, provider.generated)
            assertEquals(2, backend.registrations)
        } finally {
            backend.engine.close()
        }
    }

    @Test
    fun restoreReplacesRevokedIdentityAndReportsTemporaryFailureWithoutLosingCredentials() = runTest {
        val storage = MemorySecureStorage()
        val identities = DeviceIdentityStorage(storage)
        val provider = FakeKeyProvider()
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(storage, provider, "Phone", backend.engine)
            core.login("alice@example.com", "password")
            val first = assertNotNull(identities.get(1))
            val devices = backend.devices.getValue(1)
            devices[0] = devices[0].copy(revokedAt = "2026-12-01T12:00:00Z")
            assertIs<SessionRestoreResult.Authenticated>(core.restoreSession())
            val replacement = assertNotNull(identities.get(1))
            assertNotEquals(first.dkid, replacement.dkid)
            assertEquals(listOf(first.keyAlias), provider.deleted)

            backend.listStatus = HttpStatusCode.ServiceUnavailable
            val result = assertIs<SessionRestoreResult.Failed>(core.restoreSession())
            assertEquals(MobileCoreErrorCode.SERVER_ERROR, result.error.code)
            assertNotNull(storage.get("refreshToken"))
            assertEquals(replacement, identities.get(1))
            assertEquals(2, provider.generated)
            backend.listStatus = HttpStatusCode.OK
            assertIs<SessionRestoreResult.Authenticated>(core.restoreSession())
            assertEquals(replacement, identities.get(1))
        } finally {
            backend.engine.close()
        }
    }

    @Test
    fun noIdentityIsCreatedWithoutAnAuthenticatedUserId() = runTest {
        val provider = FakeKeyProvider()
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(MemorySecureStorage(), provider, "Phone", backend.engine)
            assertIs<SessionRestoreResult.Unauthenticated>(core.restoreSession())
            assertTrue(backend.requests.isEmpty())
            backend.omitUserId = true
            assertEquals(MobileCoreErrorCode.UNKNOWN_ERROR, assertFailsWith<MobileCoreException> {
                core.login("alice@example.com", "password")
            }.code)
            assertEquals(0, provider.generated)
            assertEquals(0, backend.registrations)
        } finally {
            backend.engine.close()
        }
    }

    @Test
    fun legacyFactoryPreservesAuthenticationWithoutDeviceRegistration() = runTest {
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(MemorySecureStorage(), backend.engine)
            core.login("alice@example.com", "password")
            assertIs<SessionRestoreResult.Authenticated>(core.restoreSession())
            assertEquals(0, backend.registrations)
            assertFalse(backend.requests.any { it.endsWith("/devices") })
            core.logout()
        } finally {
            backend.engine.close()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun accountSwitchWaitsUntilThePreviousUsersRegistrationFinishes() = runTest {
        val storage = MemorySecureStorage()
        val identities = DeviceIdentityStorage(storage)
        val provider = FakeKeyProvider()
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(storage, provider, "Phone", backend.engine)
            backend.listEntered = CompletableDeferred()
            backend.releaseList = CompletableDeferred()
            val firstLogin = async { core.login("alice@example.com", "password") }
            backend.listEntered!!.await()
            val secondLogin = async { core.login("bob@example.com", "password") }
            runCurrent()
            assertFalse(secondLogin.isCompleted)
            assertEquals(1, backend.requests.count { it == "POST /auth/login" })
            backend.releaseList!!.complete(Unit)
            firstLogin.await()
            secondLogin.await()
            val first = assertNotNull(identities.get(1))
            val second = assertNotNull(identities.get(2))
            assertEquals(first.dkid, backend.devices.getValue(1).single().keyId)
            assertEquals(second.dkid, backend.devices.getValue(2).single().keyId)
            assertNotEquals(first.dkid, second.dkid)
        } finally {
            backend.releaseList?.complete(Unit)
            backend.engine.close()
        }
    }

    @Test
    fun failedPreparationAfterLoginCanBeRetriedThroughSessionRestoration() = runTest {
        val storage = MemorySecureStorage()
        val provider = FakeKeyProvider()
        val backend = Backend()
        try {
            val core = MobileCoreFactory.create(storage, provider, "Phone", backend.engine)
            backend.listStatus = HttpStatusCode.ServiceUnavailable
            assertEquals(MobileCoreErrorCode.SERVER_ERROR, assertFailsWith<MobileCoreException> {
                core.login("alice@example.com", "password")
            }.code)
            assertNotNull(storage.get("refreshToken"))
            assertEquals(0, provider.generated)
            backend.listStatus = HttpStatusCode.OK
            assertIs<SessionRestoreResult.Authenticated>(core.restoreSession())
            assertNotNull(DeviceIdentityStorage(storage).get(1))
            assertEquals(1, provider.generated)
        } finally {
            backend.engine.close()
        }
    }

    private class Backend {
        val devices = mutableMapOf<Long, MutableList<DeviceDto>>()
        val requests = mutableListOf<String>()
        var registrations = 0
        var omitUserId = false
        var listStatus = HttpStatusCode.OK
        var listEntered: CompletableDeferred<Unit>? = null
        var releaseList: CompletableDeferred<Unit>? = null

        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            requests.add("${request.method.value} $path")
            suspend fun body() = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            val headers = headersOf(HttpHeaders.ContentType, "application/json")
            val userId = request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer access-")?.toLongOrNull()
            when {
                path == "/auth/login" -> {
                    val id = if (body().getValue("identifier").jsonPrimitive.content == "alice@example.com") 1 else 2
                    respond("""{"accessToken":"access-$id","refreshToken":"refresh-$id"}""", HttpStatusCode.OK, headers)
                }
                path == "/auth/refresh" -> {
                    val id = body().getValue("refreshToken").jsonPrimitive.content.removePrefix("refresh-").toLong()
                    respond("""{"accessToken":"access-$id","refreshToken":"refresh-$id"}""", HttpStatusCode.OK, headers)
                }
                userId == null -> respond("{}", HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.WWWAuthenticate, "Bearer"))
                path == "/auth/logout" -> respond("", HttpStatusCode.NoContent)
                path == "/users/me" -> respond(
                    """{"id":${if (omitUserId) "null" else userId},"email":"user@example.com","username":"user","firstName":"Test","lastName":"User","role":"STUDENT"}""",
                    HttpStatusCode.OK, headers
                )
                path == "/devices" && request.method == HttpMethod.Get -> {
                    listEntered?.complete(Unit)
                    releaseList?.await()
                    respond(Json.encodeToString(devices[userId].orEmpty()), listStatus, headers)
                }
                path == "/devices" && request.method == HttpMethod.Post -> {
                    val payload = body()
                    assertEquals(setOf("name", "publicKey"), payload.keys)
                    val publicKey = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
                        .decode(payload.getValue("publicKey").jsonPrimitive.content)
                    val device = DeviceDto(
                        id = (++registrations).toLong(),
                        keyId = DeviceKeyEncoding.computeDkid(publicKey),
                        name = payload.getValue("name").jsonPrimitive.content,
                        createdAt = "2026-12-01T10:00:00Z"
                    )
                    devices.getOrPut(userId) { mutableListOf() }.add(device)
                    respond(Json.encodeToString(device), HttpStatusCode.Created, headers)
                }
                else -> error("Unexpected request: $path")
            }
        }
    }
}
