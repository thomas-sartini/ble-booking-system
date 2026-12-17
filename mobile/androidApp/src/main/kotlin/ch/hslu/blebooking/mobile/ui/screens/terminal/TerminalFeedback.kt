package ch.hslu.blebooking.mobile.ui.screens.terminal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.ble.common.*
import ch.hslu.blebooking.mobile.ui.theme.BleTheme

@Composable
internal fun TicketPreviewCard(state: CheckInUiState, onReloadBooking: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    val success = state.message == CheckInMessage.TICKET_READY ||
        state.message == CheckInMessage.COMPLETED
    // Same split as iOS: an unconfirmed or retryable result is a warning, not a failure.
    val warning = state.message == CheckInMessage.UNKNOWN || state.message == CheckInMessage.RETRYABLE
    val error = state.message != null && !success && !warning
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = when {
            success -> colors.primaryContainer
            warning -> colors.tertiaryContainer
            error -> colors.errorContainer
            else -> colors.surfaceVariant
        }),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text(stringResource(R.string.ticket_booking_loading))
            }
            state.message?.let { Text(stringResource(it.resourceId()), fontWeight = FontWeight.Medium) }
            if (!state.loading && state.booking == null && !state.pendingRecovery &&
                state.message != CheckInMessage.CHOOSE_BOOKING) {
                TextButton(onClick = onReloadBooking) { Text(stringResource(R.string.session_restore_retry)) }
            }
        }
    }
}

private fun CheckInMessage.resourceId(): Int = when (this) {
    CheckInMessage.TICKET_READY -> R.string.ticket_preview_ready
    CheckInMessage.CHOOSE_BOOKING -> R.string.ticket_choose_booking
    CheckInMessage.BOOKING_UNAVAILABLE -> R.string.ticket_booking_unavailable
    CheckInMessage.NETWORK -> R.string.ticket_network
    CheckInMessage.SESSION_EXPIRED -> R.string.bookings_session_expired
    CheckInMessage.FORBIDDEN -> R.string.ticket_forbidden
    CheckInMessage.DEVICE -> R.string.ticket_device
    CheckInMessage.OUTSIDE_WINDOW -> R.string.ticket_outside_window
    CheckInMessage.NO_TERMINAL -> R.string.ticket_no_terminal
    CheckInMessage.EXPIRED -> R.string.ticket_expired
    CheckInMessage.INVALID_RESPONSE -> R.string.ticket_invalid_response
    CheckInMessage.CONNECTION_FAILED -> R.string.terminal_secure_connection_failed
    CheckInMessage.UNAVAILABLE -> R.string.ticket_unavailable
    CheckInMessage.BLUETOOTH_UNAVAILABLE -> R.string.terminal_bluetooth_unavailable
    CheckInMessage.TERMINAL_UNREACHABLE -> R.string.terminal_unreachable
    CheckInMessage.CONNECTION_TIMED_OUT -> R.string.terminal_connection_timed_out
    CheckInMessage.SECURITY_FAILED -> R.string.terminal_security_failed
    CheckInMessage.TERMINAL_REJECTED -> R.string.terminal_action_rejected
    CheckInMessage.DOOR_OPEN -> R.string.terminal_door_open
    CheckInMessage.NOT_IMPLEMENTED -> R.string.ticket_not_implemented
    CheckInMessage.FAILED -> R.string.ticket_failed
    CheckInMessage.RETRYABLE -> R.string.ticket_storage_retry
    CheckInMessage.COMPLETED -> R.string.terminal_action_completed
    CheckInMessage.UNKNOWN -> R.string.terminal_action_unknown
}

@Preview(name = "Ticket accepted", showBackground = true)
@Composable
private fun TicketAcceptedPreview() {
    BleTheme { TicketPreviewCard(CheckInUiState(message = CheckInMessage.TICKET_READY)) }
}

@Preview(name = "Ticket rejected", showBackground = true)
@Composable
private fun TicketRejectedPreview() {
    BleTheme { TicketPreviewCard(CheckInUiState(message = CheckInMessage.OUTSIDE_WINDOW)) }
}
