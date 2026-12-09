package ch.hslu.blebooking.mobile.feature.terminal.model

/** Routing metadata for an unresolved check-in or check-out; signed data stays in the core. */
data class PendingOperationInfo(
    val bookingId: Long,
    val resourceId: Long,
    val action: String = "CHECK_IN"
)
