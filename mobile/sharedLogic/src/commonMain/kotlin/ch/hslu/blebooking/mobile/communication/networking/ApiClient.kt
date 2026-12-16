package ch.hslu.blebooking.mobile.communication.networking

import ch.hslu.blebooking.mobile.communication.networking.dto.entity.BookingDto
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.DeviceDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.*
import ch.hslu.blebooking.mobile.communication.networking.dto.request.IssueTicketRequest
import ch.hslu.blebooking.mobile.communication.networking.dto.response.*
import ch.hslu.blebooking.mobile.communication.networking.dto.response.TicketResponse

/** Backend operations used by application services; responses retain transport-level errors. */
internal interface ApiClient {

    /** Requests a fresh check-in ticket for [bookingId] and the device in [request]. */
    suspend fun issueCheckInTicket(bookingId: Long, request: IssueTicketRequest): ApiResult<TicketResponse>

    /** Uploads terminal receipts so the backend can record completed access actions. */
    suspend fun uploadReceipts(request: ReceiptUploadRequestDto): ApiResult<ReceiptUploadResponseDto>

    /** Exchanges user credentials for access and refresh tokens. */
    suspend fun login(
        request: LoginRequestDto
    ): ApiResult<LoginResponseDto>

    /** Public email-only request. The backend returns an empty 202 response. */
    suspend fun requestPasswordReset(request: PasswordResetRequestDto): ApiResult<Unit>

    /** Ends the backend session represented by [request]. */
    suspend fun logout(
        request: LogoutRequestDto
    ): ApiResult<Unit>

    /** Clears cached bearer credentials held by the HTTP authentication plugin. */
    fun clearAuthCache()

    /** Lists the signed-in user's upcoming and active bookings. */
    suspend fun getActiveBookings(): ApiResult<List<BookingDto>>

    /** Retrieves the profile associated with the current authenticated session. */
    suspend fun getUserProfile(): ApiResult<UserProfileResponseDto>

    /** Lists device registrations for the current user, including revoked entries. */
    suspend fun getDevices(): ApiResult<List<DeviceDto>>

    /** Registers the device public key and name supplied in [request]. */
    suspend fun registerDevice(
        request: RegisterDeviceRequestDto
    ): ApiResult<DeviceDto>
}
