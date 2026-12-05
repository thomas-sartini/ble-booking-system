package ch.hslu.blebooking.mobile.communication.networking

import ch.hslu.blebooking.mobile.device.deviceServiceForTest
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.token.TokenStorage
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeviceRegistrationTest {
    private val validPublicKey = "B" + "A".repeat(86)

    private class Storage : TokenStorage {
        override fun getAccessToken() = "access"
        override fun getRefreshToken() = "refresh"
        override fun storeTokens(accessToken: String, refreshToken: String) = Unit
        override fun clearTokens() = Unit
    }

    @Test
    fun registersDeviceThroughAuthenticatedCore() = runTest {
        val storage = Storage()
        val client = HttpClientFactory.create(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/devices", request.url.encodedPath)
            assertEquals("Bearer access", request.headers[HttpHeaders.Authorization])
            assertTrue(request.body.contentType?.match(ContentType.Application.Json) == true)

            val payload = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals("Pixel 8", payload["name"]?.jsonPrimitive?.content)
            assertEquals(validPublicKey, payload["publicKey"]?.jsonPrimitive?.content)

            respond(
                content = """{"id":12,"keyId":"Qm9iX3Rlc3Rfa2V5XzEyMw","name":"Pixel 8","createdAt":"2026-11-26T13:00:00Z","revokedAt":null}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }, "https://mock.test/", storage)

        try {
            val registered = deviceServiceForTest(BackendApiClient(client))
                .registerDevice("Pixel 8", validPublicKey)
            assertEquals(12L, registered.id)
            assertEquals("Qm9iX3Rlc3Rfa2V5XzEyMw", registered.keyId)
            assertEquals("Pixel 8", registered.name)
            assertFalse(registered.isRevoked)
        } finally {
            client.close()
        }
    }

    @Test
    fun listsDevicesAndDetectsRevokedDevice() = runTest {
        val storage = Storage()
        val client = HttpClientFactory.create(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/devices", request.url.encodedPath)
            assertEquals("Bearer access", request.headers[HttpHeaders.Authorization])
            respond(
                content = """[
                    {"id":12,"keyId":"Qm9iX3Rlc3Rfa2V5XzEyMw","name":"Pixel 8","createdAt":"2026-11-26T13:00:00Z","revokedAt":null},
                    {"id":10,"keyId":"T2xkX3Rlc3Rfa2V5XzEwMA","name":"Pixel 7","createdAt":"2026-11-20T10:00:00Z","revokedAt":"2026-11-26T11:00:00Z"}
                ]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }, "https://mock.test/", storage)

        try {
            val devices = deviceServiceForTest(BackendApiClient(client)).getDevices()
            assertEquals(2, devices.size)
            assertFalse(devices[0].isRevoked)
            assertTrue(devices[1].isRevoked)
        } finally {
            client.close()
        }
    }

    @Test
    fun deviceExistsProblemDetailsMapsToDeviceExistsErrorCode() = runTest {
        val storage = Storage()
        val client = HttpClientFactory.create(MockEngine {
            respond(
                content = """{"type":"about:blank","title":"Device exists","status":409,"detail":"Device key already registered.","code":"DEVICE_EXISTS"}""",
                status = HttpStatusCode.Conflict,
                headers = headersOf(HttpHeaders.ContentType, "application/problem+json")
            )
        }, "https://mock.test/", storage)

        try {
            val ex = assertFailsWith<MobileCoreException> {
                deviceServiceForTest(BackendApiClient(client))
                    .registerDevice("Pixel 8", validPublicKey)
            }
            assertEquals(MobileCoreErrorCode.DEVICE_EXISTS, ex.code)
            assertEquals("Device key already registered.", ex.message)
        } finally {
            client.close()
        }
    }
}
