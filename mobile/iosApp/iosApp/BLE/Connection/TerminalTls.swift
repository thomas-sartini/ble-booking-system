import OpenSSL

/// OpenSSL client over a pair of memory BIOs. The BLE connection owns the transport and timeouts.
final class TerminalTls {
    enum Step {
        case complete
        case waiting
        case failed
    }

    private final class Verification {
        let pin: [UInt8]
        var failed = false

        init(pin: [UInt8]) {
            self.pin = pin
        }
    }

    private static let pinSize = 65
    private static let bioCapacity = 32 * 1024
    private let ssl: OpaquePointer
    private let wire: OpaquePointer
    private let verification: Verification

    var authenticationFailed: Bool { verification.failed }
    var inputSpace: Int { BIO_ctrl_get_write_guarantee(wire) }
    var outputSize: Int { BIO_ctrl_pending(wire) }

    init?(pin: [UInt8]) {
        guard pin.count == Self.pinSize, pin.first == 4,
              let context = SSL_CTX_new(TLS_client_method()) else { return nil }
        defer { SSL_CTX_free(context) }

        let verification = Verification(pin: pin)
        SSL_CTX_set_cert_verify_callback(context, { store, argument in
            guard let store, let argument else { return 0 }
            let verification = Unmanaged<Verification>.fromOpaque(argument).takeUnretainedValue()
            if terminal_tls_peer_certificate_count(store) == 1,
               TerminalTls.isTerminalLeaf(X509_STORE_CTX_get0_cert(store), pin: verification.pin) {
                X509_STORE_CTX_set_error(store, X509_V_OK)
                return 1
            }

            verification.failed = true
            X509_STORE_CTX_set_error(store, X509_V_ERR_APPLICATION_VERIFICATION)
            return 0
        }, Unmanaged.passUnretained(verification).toOpaque())
        SSL_CTX_set_verify(context, SSL_VERIFY_PEER, nil)
        _ = SSL_CTX_set_options(context, terminal_tls_no_ticket_option() | terminal_tls_no_renegotiation_option())
        terminal_tls_set_session_cache_mode(context, Int(SSL_SESS_CACHE_OFF))
        terminal_tls_set_max_cert_list(context, 16 * 1024)

        guard terminal_tls_set_min_proto_version(context, TLS1_2_VERSION) == 1,
              terminal_tls_set_max_proto_version(context, TLS1_2_VERSION) == 1,
              SSL_CTX_set_cipher_list(context, "ECDHE-ECDSA-AES128-GCM-SHA256") == 1,
              terminal_tls_set_groups(context, "P-256") == 1,
              terminal_tls_set_signature_algorithms(context, "ECDSA+SHA256") == 1,
              let ssl = SSL_new(context) else { return nil }

        var internalBio: OpaquePointer?
        var wireBio: OpaquePointer?
        guard BIO_new_bio_pair(&internalBio, Self.bioCapacity, &wireBio, Self.bioCapacity) == 1,
              let internalBio, let wireBio else {
            BIO_free(internalBio)
            BIO_free(wireBio)
            SSL_free(ssl)
            return nil
        }

        // SSL owns the internal BIO. Swift retains the callback state for the lifetime of SSL.
        SSL_set_bio(ssl, internalBio, internalBio)
        SSL_set_connect_state(ssl)
        self.ssl = ssl
        wire = wireBio
        self.verification = verification
    }

    deinit {
        SSL_free(ssl)
        BIO_free(wire)
    }

    func handshake() -> Step {
        ERR_clear_error()
        let step = stepResult(SSL_do_handshake(ssl))
        if step == .complete,
           terminal_tls_get_extms_support(ssl) != 1 || SSL_session_reused(ssl) != 0 {
            return .failed
        }
        return step
    }

    func read(into bytes: UnsafeMutablePointer<UInt8>, capacity: Int, count: inout Int) -> Step {
        ERR_clear_error()
        return stepResult(SSL_read_ex(ssl, bytes, capacity, &count))
    }

    func write(_ bytes: UnsafePointer<UInt8>, count: Int) -> Step {
        var written = 0
        ERR_clear_error()
        let step = stepResult(SSL_write_ex(ssl, bytes, count, &written))
        return step == .complete && written != count ? .failed : step
    }

    func feed(_ bytes: UnsafePointer<UInt8>, count: Int) -> Int {
        Int(BIO_write(wire, bytes, Int32(count)))
    }

    func drain(into bytes: UnsafeMutablePointer<UInt8>, capacity: Int) -> Int {
        Int(BIO_read(wire, bytes, Int32(capacity)))
    }

    private func stepResult(_ result: Int32) -> Step {
        if result == 1 { return .complete }
        switch SSL_get_error(ssl, result) {
        case SSL_ERROR_WANT_READ, SSL_ERROR_WANT_WRITE: return .waiting
        default: return .failed
        }
    }

    private static func isTerminalLeaf(_ leaf: OpaquePointer?, pin: [UInt8]) -> Bool {
        guard let leaf,
              X509_check_ca(leaf) == 0,
              X509_check_certificate_times(nil, leaf, nil) == 1,
              X509_get_extension_flags(leaf) & UInt32(EXFLAG_INVALID | EXFLAG_CRITICAL | EXFLAG_DUPLICATE) == 0,
              X509_NAME_cmp(X509_get_subject_name(leaf), X509_get_issuer_name(leaf)) == 0 else { return false }

        let usage = X509_get_key_usage(leaf)
        let extendedUsage = X509_get_extended_key_usage(leaf)
        guard usage != UInt32.max, usage & UInt32(KU_DIGITAL_SIGNATURE) != 0,
              extendedUsage != UInt32.max, extendedUsage & UInt32(XKU_SSL_SERVER) != 0,
              let key = X509_get0_pubkey(leaf), EVP_PKEY_is_a(key, "EC") == 1 else { return false }

        var group = [CChar](repeating: 0, count: 32)
        guard EVP_PKEY_get_group_name(key, &group, group.count, nil) == 1,
              let name = group.withUnsafeBufferPointer({ $0.baseAddress.flatMap(String.init(validatingCString:)) }),
              name == "prime256v1" || name == "P-256" || name == "secp256r1" else { return false }

        var point = [UInt8](repeating: 0, count: pinSize)
        var size = 0
        guard EVP_PKEY_get_octet_string_param(key, OSSL_PKEY_PARAM_PUB_KEY, &point, point.count, &size) == 1,
              size == pinSize,
              CRYPTO_memcmp(point, pin, pinSize) == 0 else { return false }
        return X509_verify(leaf, key) == 1
    }
}
