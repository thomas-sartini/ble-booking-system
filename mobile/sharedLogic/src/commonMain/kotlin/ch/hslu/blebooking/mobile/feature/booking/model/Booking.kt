package ch.hslu.blebooking.mobile.feature.booking.model

import kotlin.time.Instant

data class Booking(
    val id: String,
    val resourceId: String,
    val startTime: Instant,
    val endTime: Instant,
    val status: BookingStatus,
    val resourceName: String? = null,
    val resourcePosition: String? = null
)