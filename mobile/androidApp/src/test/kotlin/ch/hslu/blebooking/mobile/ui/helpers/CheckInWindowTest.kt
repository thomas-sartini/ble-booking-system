package ch.hslu.blebooking.mobile.ui.helpers

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlin.time.Instant

class CheckInWindowTest {
    private val start = Instant.parse("2026-01-01T10:00:00Z")
    private val end = Instant.parse("2026-01-01T11:00:00Z")

    private fun allowed(now: String) = canCheckInNow(start, end, Instant.parse(now))

    @Test
    fun opensTenMinutesBeforeStart() {
        assertFalse(allowed("2026-01-01T09:49:59Z"))
        assertTrue(allowed("2026-01-01T09:50:00Z"))
    }

    @Test
    fun closesTenMinutesBeforeEnd() {
        assertTrue(allowed("2026-01-01T10:50:00Z"))
        assertFalse(allowed("2026-01-01T10:50:01Z"))
    }

    @Test
    fun isOpenDuringTheBooking() {
        assertTrue(allowed("2026-01-01T10:30:00Z"))
    }
}
