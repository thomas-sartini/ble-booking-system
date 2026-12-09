package ch.hslu.blebooking.mobile.ble.connection

import ch.hslu.blebooking.mobile.api.ble.*
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.device.DeviceKeyFormats
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.tls.*
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Vector

/** Pins the terminal key and permits only its TLS 1.2 profile; Bouncy Castle handles TLS. */
internal class PinnedTlsClient(terminalPublicKey: String) : DefaultTlsClient(BcTlsCrypto(SecureRandom())) {
    private val pin = decodePin(terminalPublicKey)
    override fun getSupportedVersions(): Array<ProtocolVersion> = arrayOf(ProtocolVersion.TLSv12)

    override fun getSupportedCipherSuites(): IntArray =
        intArrayOf(CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256)

    override fun getSupportedGroups(namedGroupRoles: Vector<*>): Vector<Int> =
        Vector(listOf(NamedGroup.secp256r1))

    override fun getSupportedSignatureAlgorithms(): Vector<SignatureAndHashAlgorithm> =
        Vector(listOf(SignatureAndHashAlgorithm(HashAlgorithm.sha256, SignatureAlgorithm.ecdsa)))

    override fun getSessionToResume(): TlsSession? = null
    override fun requiresExtendedMasterSecret() = true
    override fun requiresCloseNotify() = true
    override fun getRenegotiationPolicy() = RenegotiationPolicy.DENY
    override fun getMaxCertificateChainLength() = 1
    override fun getMaxHandshakeMessageSize() = 16 * 1024
    override fun getHandshakeTimeoutMillis() = 10_000

    override fun getAuthentication(): TlsAuthentication = object : TlsAuthentication {
        override fun getClientCredentials(request: CertificateRequest): TlsCredentials? = null

        override fun notifyServerCertificate(serverCertificate: TlsServerCertificate) {
            try {
                val chain = serverCertificate.certificate
                require(chain.length == 1)
                verifyCertificate(chain.getCertificateAt(0).encoded)
            } catch (_: Exception) {
                throw TlsFatalAlert(AlertDescription.bad_certificate,
                    BleTransportFailure(BleError.TERMINAL_AUTHENTICATION_FAILED))
            }
        }
    }

    internal fun verifyCertificate(encoded: ByteArray) {
        val input = ByteArrayInputStream(encoded)
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(input) as X509Certificate
        require(input.available() == 0)
        certificate.checkValidity()
        require(!certificate.hasUnsupportedCriticalExtension())
        require(certificate.basicConstraints == -1)
        require(certificate.keyUsage?.getOrNull(0) == true)
        require(certificate.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.1") == true)
        require(MessageDigest.isEqual(pin, DeviceKeyFormats.publicKeySec1(certificate.publicKey)))
        // The contract provisions a self-signed leaf with this exact key.
        certificate.verify(certificate.publicKey)
        // CertificateVerify/ServerKeyExchange and Finished remain verified by Bouncy Castle.
    }

    override fun notifyHandshakeComplete() {
        super.notifyHandshakeComplete()
        if (context.serverVersion != ProtocolVersion.TLSv12) {
            throw BleTransportFailure(BleError.UNSUPPORTED_SECURITY_PROFILE)
        }
        if (context.securityParametersConnection.isResumedSession ||
            !context.securityParametersConnection.isExtendedMasterSecret) {
            throw BleTransportFailure(BleError.TLS_HANDSHAKE_FAILED)
        }
    }

    private fun decodePin(value: String): ByteArray = try {
        require(value.matches(Regex("[A-Za-z0-9_-]{87}")))
        Base64.getUrlDecoder().decode(value).also {
            require(it.size == 65 && it.first() == 4.toByte())
            require(Base64.getUrlEncoder().withoutPadding().encodeToString(it) == value)
            val point = ECNamedCurveTable.getByName("secp256r1").curve.decodePoint(it)
            require(!point.isInfinity && point.isValid)
        }
    } catch (_: Exception) { throw BleTransportFailure(BleError.TERMINAL_AUTHENTICATION_FAILED) }
}
