package ch.hslu.blebooking.mobile.feature.booking

import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.BookingDto
import ch.hslu.blebooking.mobile.communication.networking.dto.entity.BookingResourceDto
import ch.hslu.blebooking.mobile.feature.booking.model.BookingStatus
import ch.hslu.blebooking.mobile.feature.session.FakeApiClient
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class BookingServiceTest {
    private val api = FakeApiClient()
    private val service = BookingService(api)

    private fun booking(
        id: Long = 1,
        status: String = "BOOKED",
        start: String = "2026-01-01T10:00:00Z",
        end: String = "2026-01-01T11:00:00Z"
    ) = BookingDto(id, BookingResourceDto(5, "Desk 5", "Floor 2"), start, end, status)

    private fun respondWith(vararg bookings: BookingDto) {
        api.bookingsResult = ApiResult.Success(HttpStatusCode.OK, bookings.toList())
    }

    @Test
    fun mapsBackendBookingToDomainModel() = runTest {
        respondWith(booking())

        val result = service.getActiveBookings().single()

        assertEquals("1", result.id)
        assertEquals("5", result.resourceId)
        assertEquals("Desk 5", result.resourceName)
        assertEquals("Floor 2", result.resourcePosition)
        assertEquals(Instant.parse("2026-01-01T10:00:00Z"), result.startTime)
        assertEquals(Instant.parse("2026-01-01T11:00:00Z"), result.endTime)
        assertEquals(BookingStatus.BOOKED, result.status)
    }

    @Test
    fun keepsOnlyBookedAndCheckedInBookings() = runTest {
        respondWith(
            booking(1, "BOOKED"), booking(2, "CHECKED_IN"), booking(3, "COMPLETED"),
            booking(4, "CANCELLED"), booking(5, "NO_SHOW")
        )

        assertEquals(listOf("1", "2"), service.getActiveBookings().map { it.id })
    }

    @Test
    fun rejectsMalformedBookings() = runTest {
        listOf(
            booking(status = "UNKNOWN"),
            booking(start = "tomorrow"),
            booking(start = "2026-01-01T11:00:00Z", end = "2026-01-01T10:00:00Z")
        ).forEach { invalid ->
            respondWith(invalid)
            val error = assertFailsWith<MobileCoreException> { service.getActiveBookings() }
            assertEquals(MobileCoreErrorCode.UNKNOWN_ERROR, error.code)
        }
    }

    @Test
    fun mapsTransportFailuresToCoreErrors() = runTest {
        val cases = mapOf<ApiResult.Error, MobileCoreErrorCode>(
            ApiResult.HttpError(HttpStatusCode.Unauthorized, "Expired") to MobileCoreErrorCode.UNAUTHORIZED,
            ApiResult.HttpError(HttpStatusCode.BadGateway, "") to MobileCoreErrorCode.SERVER_ERROR,
            ApiResult.Timeout(RuntimeException("slow")) to MobileCoreErrorCode.NETWORK_ERROR
        )
        cases.forEach { (failure, code) ->
            api.bookingsResult = failure
            val error = assertFailsWith<MobileCoreException> { service.getActiveBookings() }
            assertEquals(code, error.code)
        }
    }
}
