package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.api.main.MobileCoreFactory
import ch.hslu.blebooking.mobile.communication.networking.BackendApiClient
import ch.hslu.blebooking.mobile.communication.networking.HttpClientFactory
import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import ch.hslu.blebooking.mobile.feature.terminal.FakeKeyProvider
import ch.hslu.blebooking.mobile.feature.terminal.FakeTerminal
import ch.hslu.blebooking.mobile.feature.terminal.MemorySecureStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class PasswordResetApiTest {
    private fun createCore(engine: MockEngine): MobileCoreApi = MobileCoreFactory.create(
        secureStorage = MemorySecureStorage(),
        deviceKeyProvider = FakeKeyProvider(),
        deviceName = "Test phone",
        bleManager = FakeTerminal(),
        httpClientEngine = engine
    )

    @Test
    fun sendsOnlyEmailAndReturnsTheSameConfirmationForBothAddresses() = runTest {
        val sentAddresses = mutableListOf<String>()
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/auth/password-reset", request.url.encodedPath)
            assertTrue(request.url.parameters.isEmpty())
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(ContentType.Application.Json, request.body.contentType?.withoutParameters())
            val expected = listOf("member@example.com", "other@example.com")[sentAddresses.size]
            assertEquals(
                buildJsonObject { put("email", expected) },
                Json.parseToJsonElement(request.body.toByteArray().decodeToString())
            )
            sentAddresses += expected
            respond("", HttpStatusCode.Accepted)
        }

        val core = createCore(engine)
        try {
            core.requestPasswordReset(" member@example.com ")
            core.requestPasswordReset("other@example.com")
            assertEquals(2, sentAddresses.size)
        } finally {
            engine.close()
        }
    }

    @Test
    fun invalidInputDoesNotReachTheBackend() = runTest {
        val engine = MockEngine { error("Invalid email must not make an HTTP request") }
        val core = createCore(engine)
        try {
            for (email in listOf("", "not-an-email", "person@host", "person @example.com", "x".repeat(244) + "@example.com")) {
                val error = assertFailsWith<MobileCoreException> { core.requestPasswordReset(email) }
                assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, error.code)
            }
            assertTrue(engine.requestHistory.isEmpty())
        } finally {
            engine.close()
        }
    }

    @Test
    fun httpFailuresExposeSafeCoreErrors() = runTest {
        val cases = mapOf(
            HttpStatusCode.BadRequest to MobileCoreErrorCode.VALIDATION_ERROR,
            HttpStatusCode.Unauthorized to MobileCoreErrorCode.SERVER_ERROR,
            HttpStatusCode.NotFound to MobileCoreErrorCode.SERVER_ERROR,
            HttpStatusCode.TooManyRequests to MobileCoreErrorCode.TOO_MANY_REQUESTS,
            HttpStatusCode.ServiceUnavailable to MobileCoreErrorCode.SERVER_ERROR
        )
        for ((status, code) in cases) {
            val engine = MockEngine { respond("Internal account detail", status) }
            val core = createCore(engine)
            try {
                val error = assertFailsWith<MobileCoreException> {
                    core.requestPasswordReset("person@example.com")
                }
                assertEquals(code, error.code)
                assertEquals(code.message, error.message)
                assertNull(error.cause)
                assertEquals(1, engine.requestHistory.size)
            } finally {
                engine.close()
            }
        }
    }

    @Test
    fun resetNeverSendsOrRefreshesExistingSessionCredentials() = runTest {
        val tokens = TokenManager(MemorySecureStorage())
        tokens.storeTokens("current-access", "current-refresh")
        val engine = MockEngine { request ->
            assertEquals("/auth/password-reset", request.url.encodedPath)
            assertNull(request.headers[HttpHeaders.Authorization])
            respond(
                "Private account details",
                HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.WWWAuthenticate, "Bearer")
            )
        }
        val client = HttpClientFactory.create(engine, "https://example.test/", tokens)
        try {
            val auth = AuthManager(tokens, BackendApiClient(client))
            assertFailsWith<MobileCoreException> { auth.requestPasswordReset("member@example.com") }
            assertEquals(1, engine.requestHistory.size)
            assertEquals("current-access", tokens.getAccessToken())
            assertEquals("current-refresh", tokens.getRefreshToken())
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun connectivityFailuresAllowAnotherSubmission() = runTest {
        var attempts = 0
        val engine = MockEngine {
            when (attempts++) {
                0 -> throw IOException("Connection unavailable")
                1 -> throw HttpRequestTimeoutException(it.url.toString(), 100)
                else -> respond("", HttpStatusCode.Accepted)
            }
        }
        val core = createCore(engine)
        try {
            repeat(2) {
                val error = assertFailsWith<MobileCoreException> {
                    core.requestPasswordReset("person@example.com")
                }
                assertEquals(MobileCoreErrorCode.NETWORK_ERROR, error.code)
            }
            core.requestPasswordReset("person@example.com")
            assertEquals(3, attempts)
        } finally {
            engine.close()
        }
    }

    @Test
    fun cancellationAllowsANewRequest() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var attempts = 0
        val engine = MockEngine {
            attempts++
            started.complete(Unit)
            release.await()
            respond("", HttpStatusCode.Accepted)
        }
        val core = createCore(engine)
        try {
            val first = async { core.requestPasswordReset("person@example.com") }
            started.await()
            first.cancelAndJoin()
            assertTrue(first.isCancelled)

            release.complete(Unit)
            core.requestPasswordReset("person@example.com")
            assertEquals(2, attempts)
        } finally {
            release.complete(Unit)
            engine.close()
        }
    }
}
