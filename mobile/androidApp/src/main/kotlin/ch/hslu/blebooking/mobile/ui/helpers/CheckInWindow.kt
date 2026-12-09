package ch.hslu.blebooking.mobile.ui.helpers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Instant

private const val CHECK_IN_WINDOW_OFFSET_SECONDS = 10 * 60L

/** Matches backend policy: start − 10 min through end − 10 min, inclusive. */
fun canCheckInNow(startTime: Instant, endTime: Instant, now: Instant): Boolean {
    val opensAt = startTime.epochSeconds - CHECK_IN_WINDOW_OFFSET_SECONDS
    val closesAt = endTime.epochSeconds - CHECK_IN_WINDOW_OFFSET_SECONDS
    return now.epochSeconds in opensAt..closesAt
}

/** Refreshes while a screen is visible so booking actions appear/disappear at the window edges. */
@Composable
fun rememberCurrentInstant(): Instant {
    val now = produceState(Clock.System.now()) {
        while (true) {
            value = Clock.System.now()
            delay(15_000)
        }
    }
    return now.value
}
