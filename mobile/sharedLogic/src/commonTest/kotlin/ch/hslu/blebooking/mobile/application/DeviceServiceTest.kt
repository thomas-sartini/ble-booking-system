package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.device.deviceServiceForTest
import ch.hslu.blebooking.mobile.communication.dto.model.DeviceDto
import ch.hslu.blebooking.mobile.communication.dto.request.RegisterDeviceRequestDto
import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DeviceServiceTest {
    private val validPublicKey = "B" + "A".repeat(86) // 87 base64url chars

    private val activeDto = DeviceDto(
        id = 12L,
        keyId = "Qm9iX3Rlc3Rfa2V5XzEyMw",
        name = "Pixel 8",
        createdAt = "2026-11-26T13:00:00Z",
        revokedAt = null
    )

    private val revokedDto = DeviceDto(
        id = 11L,
        keyId = "T2xkX3Rlc3Rfa2V5XzExMQ",
        name = "Pixel 7",
        createdAt = "2026-11-20T10:00:00Z",
        revokedAt = "2026-11-26T12:00:00Z"
    )

    @Test
    fun getDevicesMapsActiveAndRevokedEntries() = runTest {
        val api = mock<ApiClient>()
        everySuspend { api.getDevices() } returns ApiResult.Success(
            HttpStatusCode.OK,
            listOf(activeDto, revokedDto)
        )

        val devices = deviceServiceForTest(api).getDevices()

        assertEquals(2, devices.size)
        val active = devices[0]
        assertEquals(12L, active.id)
        assertEquals("Qm9iX3Rlc3Rfa2V5XzEyMw", active.keyId)
        assertEquals("Pixel 8", active.name)
        assertEquals(Instant.parse("2026-11-26T13:00:00Z"), active.createdAt)
        assertNull(active.revokedAt)
        assertFalse(active.isRevoked)

        val revoked = devices[1]
        assertEquals(11L, revoked.id)
        assertEquals(Instant.parse("2026-11-26T12:00:00Z"), revoked.revokedAt)
        assertTrue(revoked.isRevoked)
    }

    @Test
    fun registerDeviceTrimsNameAndSendsRequest() = runTest {
        val api = mock<ApiClient>()
        everySuspend {
            api.registerDevice(RegisterDeviceRequestDto("Pixel 8", validPublicKey))
        } returns ApiResult.Success(HttpStatusCode.Created, activeDto)

        val registered = deviceServiceForTest(api).registerDevice("  Pixel 8  ", validPublicKey)

        assertEquals(12L, registered.id)
        assertEquals("Qm9iX3Rlc3Rfa2V5XzEyMw", registered.keyId)
        verifySuspend { api.registerDevice(RegisterDeviceRequestDto("Pixel 8", validPublicKey)) }
    }

    @Test
    fun registerDeviceRejectsInvalidInputsLocally() = runTest {
        val api = mock<ApiClient>()
        val service = deviceServiceForTest(api)

        val invalidNames = listOf("", "   ", "A".repeat(65))
        for (badName in invalidNames) {
            val ex = assertFailsWith<MobileCoreException> {
                service.registerDevice(badName, validPublicKey)
            }
            assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, ex.code)
        }

        val invalidKeys = listOf(
            "",
            "A".repeat(86),
            "A".repeat(88),
            "A".repeat(86) + "=",
            "A".repeat(86) + "+",
            "A".repeat(86) + "/",
            "A".repeat(86) + " "
        )
        for (badKey in invalidKeys) {
            val ex = assertFailsWith<MobileCoreException> {
                service.registerDevice("Pixel 8", badKey)
            }
            assertEquals(MobileCoreErrorCode.VALIDATION_ERROR, ex.code)
            assertFalse((ex.message ?: "").contains(badKey) && badKey.isNotEmpty())
        }
    }

    @Test
    fun malformedDeviceResponseThrowsUnknownError() = runTest {
        for (bad in listOf(
            activeDto.copy(id = 0),
            activeDto.copy(createdAt = "not-a-timestamp"),
            activeDto.copy(revokedAt = "not-a-timestamp"),
            activeDto.copy(keyId = "  "),
            activeDto.copy(name = "")
        )) {
            val api = mock<ApiClient>()
            everySuspend { api.getDevices() } returns ApiResult.Success(HttpStatusCode.OK, listOf(bad))
            val ex = assertFailsWith<MobileCoreException> { deviceServiceForTest(api).getDevices() }
            assertEquals(MobileCoreErrorCode.UNKNOWN_ERROR, ex.code)
        }
    }

    @Test
    fun backendErrorsMapCorrectly() = runTest {
        val cases = listOf(
            ApiResult.HttpError(HttpStatusCode.Conflict, "Key belongs to another user", "DEVICE_EXISTS") to MobileCoreErrorCode.DEVICE_EXISTS,
            ApiResult.HttpError(HttpStatusCode.BadRequest, "Invalid key", "VALIDATION_ERROR") to MobileCoreErrorCode.VALIDATION_ERROR,
            ApiResult.HttpError(HttpStatusCode.Conflict, "Other conflict", null) to MobileCoreErrorCode.CONFLICT,
            ApiResult.HttpError(HttpStatusCode.Unauthorized, "Unauthorized", null) to MobileCoreErrorCode.UNAUTHORIZED,
            ApiResult.HttpError(HttpStatusCode.Forbidden, "Forbidden", null) to MobileCoreErrorCode.FORBIDDEN,
            ApiResult.HttpError(HttpStatusCode.ServiceUnavailable, "Unavailable", null) to MobileCoreErrorCode.SERVER_ERROR,
            ApiResult.NetworkError(RuntimeException("offline")) to MobileCoreErrorCode.NETWORK_ERROR,
            ApiResult.Timeout(RuntimeException("timeout")) to MobileCoreErrorCode.NETWORK_ERROR,
            ApiResult.DecodingError(RuntimeException("bad json")) to MobileCoreErrorCode.UNKNOWN_ERROR,
        )

        for ((error, expectedCode) in cases) {
            val api = mock<ApiClient>()
            everySuspend { api.registerDevice(any()) } returns error
            val ex = assertFailsWith<MobileCoreException> {
                deviceServiceForTest(api).registerDevice("Pixel 8", validPublicKey)
            }
            assertEquals(expectedCode, ex.code)
        }
    }
}
