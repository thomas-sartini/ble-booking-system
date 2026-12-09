package ch.hslu.blebooking.mobile.feature.device.keys

/** Public-only key information prepared by the key manager for backend registration. */
internal data class DevicePublicKey(
    val dkid: String,
    val publicKeyB64u: String
)
