import CryptoKit
import Foundation
import Security
import SharedLogic

final class IosDeviceKeyProvider: DeviceKeyProvider {
    private let storage: IosSecureStorage

    init(storage: IosSecureStorage = IosSecureStorage(
        service: (Bundle.main.bundleIdentifier ?? "com.app.default") + ".device-keys"
    )) {
        self.storage = storage
    }

    func generateKeyPair(alias: String) throws {
        guard SecureEnclave.isAvailable,
              let access = SecAccessControlCreateWithFlags(
                nil, kSecAttrAccessibleWhenUnlockedThisDeviceOnly, .privateKeyUsage, nil
              ) else { throw failure(.hardwareUnavailable) }

        let key: SecureEnclave.P256.Signing.PrivateKey
        do {
            key = try SecureEnclave.P256.Signing.PrivateKey(accessControl: access)
        } catch {
            throw failure(.keyGenerationFailed)
        }
        // CryptoKit returns an encrypted reference which only this Secure Enclave can restore.
        try check(storage.save(key: alias, value_: key.dataRepresentation.base64EncodedString()))
    }

    func hasKeyPair(alias: String) throws -> KeyPairPresence {
        let key = try loadKey(alias: alias)
        return key == nil ? .absent : .present
    }

    func getPublicKey(alias: String) throws -> KotlinByteArray {
        guard let key = try loadKey(alias: alias) else { throw failure(.keyNotFound) }
        return kotlinBytes(key.publicKey.x963Representation)
    }

    func sign(alias: String, data: KotlinByteArray) throws -> KotlinByteArray {
        guard let key = try loadKey(alias: alias) else { throw failure(.keyNotFound) }
        let payload = Data((0..<data.size).map { UInt8(bitPattern: data.get(index: $0)) })
        do {
            return kotlinBytes(try key.signature(for: payload).rawRepresentation)
        } catch {
            throw failure(.signingFailed)
        }
    }

    func deleteKeyPair(alias: String) throws {
        try check(storage.remove(key_: alias), failure: .deletionFailed)
    }

    private func loadKey(alias: String) throws -> SecureEnclave.P256.Signing.PrivateKey? {
        let result = storage.get(key_: alias)
        try check(result)
        guard let value = result.value else { return nil }
        guard let wrappedKey = Data(base64Encoded: value) else { throw failure(.invalidKey) }
        guard SecureEnclave.isAvailable else { throw failure(.hardwareUnavailable) }
        do {
            return try SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: wrappedKey)
        } catch {
            throw failure(.hardwareUnavailable)
        }
    }

    private func check(_ result: NativeStorageResult, failure reason: DeviceKeyErrorReason = .hardwareUnavailable) throws {
        if result.errorMessage != nil { throw failure(reason) }
    }

    private func failure(_ reason: DeviceKeyErrorReason) -> any Error {
        DeviceKeyException(reason: reason, message: nil, cause: nil).asError()
    }

    private func kotlinBytes(_ data: Data) -> KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(data.count))
        for (index, byte) in data.enumerated() {
            bytes.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return bytes
    }
}
