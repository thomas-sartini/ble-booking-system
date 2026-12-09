package ch.hslu.blebooking.mobile.feature.terminal.model

enum class BleAccessStatus {
    /** A matching signed terminal receipt was verified and durably recorded. */
    COMPLETED,
    /** The terminal rejected this attempt before committing; the same operation can be retried. */
    RETRYABLE,
    /** Proof may have reached the terminal: core must recover the same operation through QUERY. */
    OUTCOME_UNKNOWN
}
