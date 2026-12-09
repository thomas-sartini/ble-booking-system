package ch.hslu.blebooking.mobile.feature.terminal.crypto

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256

/** Verifies the terminal's P-256/SHA-256 signature in the protocol's raw formats. */
class TerminalSignatureVerifier {
    fun verify(publicKeySec1: ByteArray, message: ByteArray, signatureRaw: ByteArray): Boolean {
        if (publicKeySec1.size != 65 || publicKeySec1[0] != 0x04.toByte() ||
            signatureRaw.size != 64) return false
        return runCatching {
            val publicKey = CryptographyProvider.Default.get(ECDSA)
                .publicKeyDecoder(EC.Curve.P256)
                .decodeFromByteArrayBlocking(EC.PublicKey.Format.RAW.Uncompressed, publicKeySec1)
            publicKey.signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)
                .tryVerifySignatureBlocking(message, signatureRaw)
        }.getOrDefault(false)
    }
}
