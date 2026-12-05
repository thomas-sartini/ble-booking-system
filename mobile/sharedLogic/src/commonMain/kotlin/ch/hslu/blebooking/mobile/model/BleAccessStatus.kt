package ch.hslu.blebooking.mobile.model

enum class BleAccessStatus {
    /** A matching signed terminal receipt was verified and durably recorded. */
    COMPLETED,
    /** Proof may have reached the terminal: core must recover the same operation through QUERY. */
    OUTCOME_UNKNOWN
}
