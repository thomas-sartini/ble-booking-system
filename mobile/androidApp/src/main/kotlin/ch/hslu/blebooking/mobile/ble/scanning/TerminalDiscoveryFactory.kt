package ch.hslu.blebooking.mobile.ble.scanning

import android.content.Context
import android.os.SystemClock
import ch.hslu.blebooking.mobile.ble.common.BleAvailability
import ch.hslu.blebooking.mobile.ble.common.bluetoothAvailability
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

/** Each ViewModel owns a separate scanner and closes discovery when it is cleared. */
class TerminalDiscoveryFactory @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun create(scope: CoroutineScope) = TerminalDiscoveryManager(
        scanner = BleScanner(context),
        isAvailable = { bluetoothAvailability(context) == BleAvailability.READY },
        scope = scope,
        elapsedMillis = SystemClock::elapsedRealtime
    )
}
