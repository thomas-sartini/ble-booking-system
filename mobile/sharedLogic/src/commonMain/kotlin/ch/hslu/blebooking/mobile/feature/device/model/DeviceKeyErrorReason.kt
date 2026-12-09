package ch.hslu.blebooking.mobile.feature.device.model

import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider

/**
 * Reasons a native [DeviceKeyProvider] operation can fail without exposing key material.
 */
enum class DeviceKeyErrorReason {
    /** No key pair exists for the requested alias. */
    KEY_NOT_FOUND,

    /** Key generation failed in the platform keystore or secure enclave. */
    KEY_GENERATION_FAILED,

    /** Stored or returned key material does not match the EC P-256 / SEC1 contract. */
    INVALID_KEY,

    /** Signing with the private key failed or produced an invalid signature. */
    SIGNING_FAILED,

    /** Deleting the key pair from platform key storage failed. */
    DELETION_FAILED,

    /** Platform key storage hardware or OS security service is unavailable. */
    HARDWARE_UNAVAILABLE,

    /** Any other unexpected key provider failure. */
    UNKNOWN
}
