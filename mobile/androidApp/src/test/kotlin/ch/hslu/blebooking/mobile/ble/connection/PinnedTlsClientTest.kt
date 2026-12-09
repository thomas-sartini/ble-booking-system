package ch.hslu.blebooking.mobile.ble.connection

import ch.hslu.blebooking.mobile.api.ble.*
import ch.hslu.blebooking.mobile.communication.ble.model.BleError
import ch.hslu.blebooking.mobile.device.DeviceKeyFormats
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.crypto.util.PrivateKeyFactory
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.tls.*
import org.bouncycastle.tls.crypto.TlsCryptoParameters
import org.bouncycastle.tls.crypto.impl.bc.BcDefaultTlsCredentialedSigner
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto
import org.junit.Assert.*
import org.junit.Test
import okio.buffer
import okio.source
import okio.sink
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real TLS handshakes over loopback streams; no BLE device, UI or application protocol needed. */
class PinnedTlsClientTest {
    private class Identity(expired: Boolean = false, serverUsage: Boolean = true) {
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val pin = Base64.getUrlEncoder().withoutPadding().encodeToString(DeviceKeyFormats.publicKeySec1(keys.public))
        val certificate: ByteArray
        init {
            val name = X500Name("CN=Test terminal")
            val now = System.currentTimeMillis()
            certificate = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(now - 86_400_000),
                Date(now + if (expired) -1000 else 86_400_000), name, keys.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(
                    if (serverUsage) KeyPurposeId.id_kp_serverAuth else KeyPurposeId.id_kp_clientAuth))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)).encoded
        }
    }

    private class Server(private val identity: Identity, private val version: ProtocolVersion,
                         private val ems: Boolean = true) : DefaultTlsServer(BcTlsCrypto(SecureRandom())) {
        override fun getSupportedVersions() = arrayOf(version)
        override fun getSupportedCipherSuites() = intArrayOf(if (version == ProtocolVersion.TLSv13)
            CipherSuite.TLS_AES_128_GCM_SHA256 else CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256)
        override fun shouldUseExtendedMasterSecret() = ems
        override fun getCredentials(): TlsCredentials {
            val cert = crypto.createCertificate(identity.certificate)
            val chain = if (version == ProtocolVersion.TLSv13)
                Certificate(ByteArray(0), arrayOf(CertificateEntry(cert, null))) else Certificate(arrayOf(cert))
            return BcDefaultTlsCredentialedSigner(TlsCryptoParameters(context), crypto as BcTlsCrypto,
                PrivateKeyFactory.createKey(identity.keys.private.encoded), chain,
                SignatureAndHashAlgorithm(HashAlgorithm.sha256, SignatureAlgorithm.ecdsa))
        }
    }

    private fun exchange(identity: Identity, version: ProtocolVersion = ProtocolVersion.TLSv12,
                         pin: String = identity.pin, ems: Boolean = true) {
        val pool = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                listener.soTimeout = 5000
                val server = Server(identity, version, ems)
                val task = pool.submit<Unit> {
                    listener.accept().use { socket ->
                        socket.soTimeout = 5000
                        val protocol = TlsServerProtocol(socket.getInputStream(), socket.getOutputStream())
                        protocol.accept(server)
                        val record = JsonRecordStream(protocol.inputStream.source().buffer(), protocol.outputStream.sink().buffer())
                        val message = record.read { java.io.Closeable {} }
                        record.write(JsonRecordStream.validate(message))
                        protocol.close()
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { socket ->
                    socket.soTimeout = 5000
                    val client = PinnedTlsClient(pin)
                    val protocol = TlsClientProtocol(socket.getInputStream(), socket.getOutputStream())
                    protocol.connect(client)
                    val record = JsonRecordStream(protocol.inputStream.source().buffer(), protocol.outputStream.sink().buffer())
                    record.write(JsonRecordStream.validate("{\"test\":\"è\"}"))
                    assertEquals("{\"test\":\"è\"}", record.read { java.io.Closeable {} })
                    task.get(5, TimeUnit.SECONDS)
                    protocol.close()
                    return
                }
            }
        } finally { pool.shutdownNow(); pool.awaitTermination(6, TimeUnit.SECONDS) }
    }

    @Test fun tls12CarriesRecords() { exchange(Identity()) }

    @Test fun rejectsWrongPinDuringHandshake() {
        val failure = assertThrows(Exception::class.java) {
            exchange(Identity(), pin = Identity().pin)
        }
        assertEquals(BleError.TERMINAL_AUTHENTICATION_FAILED, failure.transportError(BleError.TLS_HANDSHAKE_FAILED))
    }

    @Test fun rejectsTls13Server() {
        assertThrows(Exception::class.java) { exchange(Identity(), ProtocolVersion.TLSv13) }
    }

    @Test fun rejectsTls12WithoutExtendedMasterSecret() {
        assertThrows(Exception::class.java) { exchange(Identity(), ems = false) }
    }

    @Test fun rejectsExpiredAndWrongUsageCertificates() {
        listOf(Identity(expired = true), Identity(serverUsage = false)).forEach { identity ->
            assertThrows(Exception::class.java) {
                PinnedTlsClient(identity.pin).verifyCertificate(identity.certificate)
            }
        }
    }

    @Test fun rejectsMalformedOrNonCanonicalPinsBeforeConnecting() {
        listOf("", Identity().pin + "=", "A".repeat(87)).forEach { pin ->
            assertThrows(BleTransportFailure::class.java) { PinnedTlsClient(pin) }
        }
    }
}
