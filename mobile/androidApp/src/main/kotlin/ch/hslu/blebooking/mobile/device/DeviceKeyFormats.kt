package ch.hslu.blebooking.mobile.device

import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.asn1.x9.X962Parameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.PlainDSAEncoding
import org.bouncycastle.crypto.signers.StandardDSAEncoding
import org.bouncycastle.crypto.util.PublicKeyFactory
import java.security.PublicKey

/** Encoding only: private keys and signing never pass through Bouncy Castle. */
internal object DeviceKeyFormats {
    private val curve = ECNamedCurveTable.getByName("secp256r1")

    fun publicKeySec1(key: PublicKey): ByteArray {
        val info = SubjectPublicKeyInfo.getInstance(key.encoded)
        val parameters = X962Parameters.getInstance(info.algorithm.parameters)
        require(parameters.isNamedCurve && parameters.parameters == SECObjectIdentifiers.secp256r1)
        val publicKey = PublicKeyFactory.createKey(info) as ECPublicKeyParameters
        require(!publicKey.q.isInfinity && publicKey.q.isValid)
        return publicKey.q.getEncoded(false).also { require(it.size == 65 && it[0] == 4.toByte()) }
    }

    fun signatureRaw(der: ByteArray): ByteArray {
        val (r, s) = StandardDSAEncoding.INSTANCE.decode(curve.n, der)
        require(r.signum() > 0 && s.signum() > 0)
        return PlainDSAEncoding.INSTANCE.encode(curve.n, r, s).also { require(it.size == 64) }
    }
}
