package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.BookingDto
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.DeviceDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.IssueTicketRequest
import ch.hslu.blebooking.mobile.communication.networking.dto.request.LoginRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.LogoutRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.PasswordResetRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.ReceiptUploadRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.RegisterDeviceRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.response.LoginResponseDto
import ch.hslu.blebooking.mobile.communication.networking.dto.response.ReceiptUploadResponseDto
import ch.hslu.blebooking.mobile.communication.networking.dto.response.TicketResponse
import ch.hslu.blebooking.mobile.communication.networking.dto.response.UserProfileResponseDto
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyEncoding
import io.ktor.http.HttpStatusCode
import kotlin.io.encoding.Base64

/** Backend double for the services under test: only the calls a test configures are available. */
internal class FakeApiClient : ApiClient {
    var loginResult: ApiResult<LoginResponseDto> = ApiResult.Success(HttpStatusCode.OK, LoginResponseDto("access", "refresh"))
    var logoutResult: ApiResult<Unit> = ApiResult.Success(HttpStatusCode.NoContent, Unit)
    var bookingsResult: ApiResult<List<BookingDto>> = ApiResult.Success(HttpStatusCode.OK, emptyList())

    var profileResult: ApiResult<UserProfileResponseDto> = ApiResult.Success(HttpStatusCode.OK, profile())
    var devicesResult: ApiResult<List<DeviceDto>> = ApiResult.Success(HttpStatusCode.OK, emptyList())

    /** Overrides the default registration, which accepts the key and echoes its derived key ID. */
    var registerResult: ApiResult<DeviceDto>? = null
    var registerRequests = mutableListOf<RegisterDeviceRequestDto>()

    var loginRequests = mutableListOf<LoginRequestDto>()
    var logoutRequests = mutableListOf<LogoutRequestDto>()
    var authCacheClears = 0

    override suspend fun login(request: LoginRequestDto): ApiResult<LoginResponseDto> {
        loginRequests += request
        return loginResult
    }

    override suspend fun requestPasswordReset(request: PasswordResetRequestDto): ApiResult<Unit> = unused()

    override suspend fun logout(request: LogoutRequestDto): ApiResult<Unit> {
        logoutRequests += request
        return logoutResult
    }

    override fun clearAuthCache() { authCacheClears++ }

    override suspend fun getActiveBookings(): ApiResult<List<BookingDto>> = bookingsResult

    override suspend fun issueCheckInTicket(bookingId: Long, request: IssueTicketRequest): ApiResult<TicketResponse> =
        unused()

    override suspend fun uploadReceipts(request: ReceiptUploadRequestDto): ApiResult<ReceiptUploadResponseDto> = unused()
    override suspend fun getUserProfile(): ApiResult<UserProfileResponseDto> = profileResult
    override suspend fun getDevices(): ApiResult<List<DeviceDto>> = devicesResult

    override suspend fun registerDevice(request: RegisterDeviceRequestDto): ApiResult<DeviceDto> {
        registerRequests += request
        registerResult?.let { return it }
        val publicKey = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(request.publicKey)
        return ApiResult.Success(HttpStatusCode.Created, device(100L + registerRequests.size, DeviceKeyEncoding.computeDkid(publicKey)))
    }

    private fun unused(): Nothing = throw UnsupportedOperationException("Not used by this test")
}

internal fun profile(id: Long? = 1, role: String = "STUDENT") =
    UserProfileResponseDto(id, "user@example.com", "user", "Test", "User", role)

internal fun device(id: Long, keyId: String, revokedAt: String? = null) =
    DeviceDto(id, keyId, "Phone", "2026-01-01T10:00:00Z", revokedAt)
