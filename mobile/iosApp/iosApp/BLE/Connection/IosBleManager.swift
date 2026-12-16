import CoreBluetooth
import CryptoKit
import Foundation
import SharedLogic

final class IosBleManager: NSObject, BleManager {
    func connect(
        terminal: Terminal, terminalPublicKey: String, listener: BleConnectionListener
    ) -> any BleConnection {
        ConnectionHandle(terminal: terminal, pin: terminalPublicKey, listener: listener)
    }
}

/// Kotlin may call from any thread. Create and operate all Apple transport objects on main.
private final class ConnectionHandle: NSObject, BleConnection {
    @MainActor private var session: TerminalConnection?

    init(terminal: Terminal, pin: String, listener: BleConnectionListener) {
        super.init()
        DispatchQueue.main.async {
            let session = TerminalConnection(
                deviceRef: terminal.deviceRef, publicKey: pin, listener: listener
            ) { [self] in self.session = nil }
            self.session = session
            session.start()
        }
    }

    func sendMessage(json: String, callback: BleWriteCallback) {
        DispatchQueue.main.async {
            guard let session = self.session else {
                callback.onComplete(error: .invalidState)
                return
            }
            session.send(json, callback: callback)
        }
    }

    func close() {
        DispatchQueue.main.async { self.session?.finish(nil) }
    }
}

@MainActor
private final class TerminalConnection: NSObject, @preconcurrency CBCentralManagerDelegate,
    @preconcurrency CBPeripheralDelegate, @preconcurrency StreamDelegate {
    private enum Phase {
        case idle, connecting, discovering, opening, handshaking, ready, closed
    }

    private struct Send {
        let record: NSData
        let callback: BleWriteCallback
        var encrypted = false
    }

    private let deviceRef: String
    private let publicKey: String
    private let listener: BleConnectionListener
    private let onClosed: () -> Void
    private let service = CBUUID(string: TerminalBleProfile.shared.SERVICE_UUID)
    private let psmCharacteristic = CBUUID(string: TerminalBleProfile.shared.PSM_CHARACTERISTIC_UUID)

    private var phase: Phase = .idle
    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var channel: CBL2CAPChannel?
    private var input: InputStream?
    private var output: OutputStream?
    private var tls: TerminalTls?
    private var phaseDeadline: Task<Void, Never>?
    private var sendDeadline: Task<Void, Never>?
    private var recordDeadline: Task<Void, Never>?
    private var currentSend: Send?
    private var record: Data?
    private var encryptedOutput = Data()
    private var outputOffset = 0
    private var buffer = [UInt8](repeating: 0, count: 4096)

    init(deviceRef: String, publicKey: String, listener: BleConnectionListener, onClosed: @escaping () -> Void) {
        self.deviceRef = deviceRef
        self.publicKey = publicKey
        self.listener = listener
        self.onClosed = onClosed
    }

    func start() {
        guard CBManager.authorization == .allowedAlways else {
            finish(.permissionDenied)
            return
        }

        guard UUID(uuidString: deviceRef) != nil else { finish(.deviceNotFound); return }
        guard let pin = Self.decodePin(publicKey) else { finish(.terminalAuthenticationFailed); return }
        tls = TerminalTls(pin: pin)
        guard tls != nil else { finish(.unsupportedSecurityProfile); return }

        enter(.connecting, timeout: .seconds(10), failure: .timeout)
        central = CBCentralManager(delegate: self, queue: .main, options: [
            CBCentralManagerOptionShowPowerAlertKey: false
        ])
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            guard phase == .connecting, peripheral == nil,
                  let id = UUID(uuidString: deviceRef) else { return }
            guard let device = central.retrievePeripherals(withIdentifiers: [id]).first else {
                finish(.deviceNotFound)
                return
            }
            peripheral = device
            device.delegate = self
            central.connect(device, options: nil)
        case .unauthorized:
            finish(.permissionDenied)
        case .poweredOff, .unsupported:
            finish(.unavailable)
        case .resetting, .unknown:
            if phase != .connecting { finish(.unavailable) }
        @unknown default:
            finish(.unavailable)
        }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard phase == .connecting, peripheral === self.peripheral else { return }
        enter(.discovering, timeout: .seconds(12), failure: .psmDiscoveryTimeout)
        peripheral.discoverServices([service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        if peripheral === self.peripheral { finish(.connectionFailed) }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        if peripheral === self.peripheral { finish(.disconnected) }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard phase == .discovering else { return }
        guard error == nil else { finish(.gattDiscoveryFailed); return }
        guard let discovered = peripheral.services?.first(where: { $0.uuid == service }) else {
            finish(.serviceNotFound)
            return
        }
        peripheral.discoverCharacteristics([psmCharacteristic], for: discovered)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard phase == .discovering, service.uuid == self.service else { return }
        guard error == nil,
              let characteristic = service.characteristics?.first(where: { $0.uuid == psmCharacteristic }),
              characteristic.properties.contains(.read) else {
            finish(.psmDiscoveryFailed)
            return
        }
        peripheral.readValue(for: characteristic)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard phase == .discovering, characteristic.uuid == psmCharacteristic else { return }
        guard error == nil, let value = characteristic.value else { finish(.psmDiscoveryFailed); return }
        guard value.count == 2, let low = value.first, value.last == 0, (0x80...0xFF).contains(low) else {
            finish(.invalidPsm)
            return
        }
        enter(.opening, timeout: .seconds(10), failure: .l2capConnectTimeout)
        peripheral.openL2CAPChannel(CBL2CAPPSM(low))
    }

    func peripheral(_ peripheral: CBPeripheral, didOpen channel: CBL2CAPChannel?, error: Error?) {
        guard phase == .opening else { return }
        guard error == nil, let channel else { finish(.channelOpenFailed); return }
        self.channel = channel
        input = channel.inputStream
        output = channel.outputStream
        enter(.handshaking, timeout: .seconds(10), failure: .tlsHandshakeTimeout)
        for stream in [input as Stream?, output as Stream?].compactMap({ $0 }) {
            stream.delegate = self
            stream.schedule(in: .main, forMode: .common)
            stream.open()
        }
    }

    func stream(_ stream: Stream, handle eventCode: Stream.Event) {
        guard stream === input || stream === output else { return }
        switch eventCode {
        case .openCompleted, .hasBytesAvailable, .hasSpaceAvailable:
            pump()
        case .endEncountered:
            finish(.disconnected)
        case .errorOccurred:
            finish(stream === input ? .readFailed : .writeFailed)
        default:
            break
        }
    }

    func send(_ json: String, callback: BleWriteCallback) {
        guard phase == .ready, currentSend == nil else { callback.onComplete(error: .invalidState); return }
        guard let frame = TerminalRecords.frame(json) else { callback.onComplete(error: .invalidMessage); return }
        currentSend = Send(record: frame as NSData, callback: callback)
        sendDeadline = deadline(.seconds(10), failure: .messageWriteTimeout)
        pump()
    }

    func finish(_ error: BleError?) {
        guard phase != .closed else { return }
        phase = .closed
        phaseDeadline?.cancel()
        recordDeadline?.cancel()
        sendDeadline?.cancel()
        for stream in [input as Stream?, output as Stream?].compactMap({ $0 }) {
            stream.delegate = nil
            stream.remove(from: .main, forMode: .common)
            stream.close()
        }
        input = nil
        output = nil
        channel = nil
        if let peripheral {
            peripheral.delegate = nil
            central?.cancelPeripheralConnection(peripheral)
        }
        peripheral = nil
        central?.delegate = nil
        central = nil
        tls = nil
        record = nil
        encryptedOutput.removeAll()
        let callback = currentSend?.callback
        currentSend = nil
        callback?.onComplete(error: error ?? .disconnected)
        listener.onClosed(error: error)
        onClosed()
    }

    private func enter(_ phase: Phase, timeout: Duration, failure: BleError) {
        self.phase = phase
        phaseDeadline?.cancel()
        phaseDeadline = deadline(timeout, failure: failure)
    }

    private func deadline(_ duration: Duration, failure: BleError) -> Task<Void, Never> {
        Task { [weak self] in
            do {
                try await Task.sleep(for: duration)
                guard !Task.isCancelled else { return }
                self?.finish(failure)
            } catch {
                return
            }
        }
    }

    /// Advance SSL only when CoreBluetooth or the core supplies I/O. Cap work per run-loop turn.
    private func pump() {
        guard let tls, let input, let output else { return }
        for _ in 0..<32 {
            var progressed = false
            let space = min(buffer.count, tls.inputSpace)
            if space > 0, input.hasBytesAvailable {
                let count = input.read(&buffer, maxLength: space)
                guard count > 0 else { finish(count == 0 ? .disconnected : .readFailed); return }
                guard tls.feed(&buffer, count: count) == count else {
                    finish(.readFailed)
                    return
                }
                progressed = true
            }

            if phase == .handshaking {
                let result = tls.handshake()
                if result == .failed {
                    finish(tls.authenticationFailed ? .terminalAuthenticationFailed : .tlsHandshakeFailed)
                    return
                }
                if result == .complete {
                    phaseDeadline?.cancel()
                    phase = .ready
                    listener.onReady()
                    progressed = true
                }
            }

            if phase == .ready {
                // Retry the exact same buffer if OpenSSL needs more wire I/O.
                if let send = currentSend, !send.encrypted {
                    let bytes = send.record.bytes.assumingMemoryBound(to: UInt8.self)
                    let result = tls.write(bytes, count: send.record.length)
                    guard result != .failed else { finish(.writeFailed); return }
                    if result == .complete {
                        currentSend?.encrypted = true
                        progressed = true
                    }
                }

                if currentSend?.encrypted != false {
                    var count = 0
                    let result = tls.read(into: &buffer, capacity: buffer.count, count: &count)
                    guard result != .failed else { finish(.disconnected); return }
                    if result == .complete {
                        guard receive(buffer.prefix(count)) else { finish(.invalidMessage); return }
                        progressed = true
                    }
                }
            }

            if output.hasSpaceAvailable {
                if encryptedOutput.isEmpty, tls.outputSize > 0 {
                    let count = tls.drain(into: &buffer, capacity: buffer.count)
                    guard count > 0 else { finish(.writeFailed); return }
                    encryptedOutput = Data(buffer.prefix(count))
                    outputOffset = 0
                }
                if !encryptedOutput.isEmpty {
                    let written = encryptedOutput.withUnsafeBytes { bytes in
                        output.write(bytes.bindMemory(to: UInt8.self).baseAddress! + outputOffset,
                                     maxLength: bytes.count - outputOffset)
                    }
                    guard written >= 0 else { finish(.writeFailed); return }
                    outputOffset += written
                    if outputOffset == encryptedOutput.count { encryptedOutput.removeAll() }
                    progressed = progressed || written > 0
                }
            }

            if let send = currentSend, send.encrypted, encryptedOutput.isEmpty,
               tls.outputSize == 0 {
                currentSend = nil
                sendDeadline?.cancel()
                send.callback.onComplete(error: nil)
            }
            if !progressed { return }
        }
        DispatchQueue.main.async { [weak self] in self?.pump() }
    }

    private func receive(_ bytes: ArraySlice<UInt8>) -> Bool {
        var remaining = bytes
        while let first = remaining.first {
            guard let bufferedCount = record?.count else {
                guard first == TerminalRecords.separator else { return false }
                record = Data()
                recordDeadline = deadline(.seconds(2), failure: .messageReadTimeout)
                remaining = remaining.dropFirst()
                continue
            }

            let delimiter = remaining.firstIndex {
                $0 == TerminalRecords.lineFeed || $0 == TerminalRecords.separator || $0 == 0x0D
            } ?? remaining.endIndex
            let fragment = remaining[..<delimiter]
            guard fragment.count <= TerminalRecords.limit - bufferedCount else { return false }
            record?.append(contentsOf: fragment)

            guard delimiter != remaining.endIndex else { return true }
            guard remaining[delimiter] == TerminalRecords.lineFeed,
                  let record, let json = TerminalRecords.validate(record) else { return false }
            self.record = nil
            recordDeadline?.cancel()
            listener.onMessageReceived(json: json)
            remaining = remaining[delimiter...].dropFirst()
        }
        return true
    }

    private static func decodePin(_ pin: String) -> [UInt8]? {
        guard pin.utf8.count == 87 else { return nil }
        let base64 = pin.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        guard let data = Data(base64Encoded: base64 + "="),
              data.base64EncodedString().replacingOccurrences(of: "+", with: "-")
                .replacingOccurrences(of: "/", with: "_") == pin + "=",
              data.count == 65, data.first == 4,
              (try? P256.Signing.PublicKey(x963Representation: data)) != nil else { return nil }
        return Array(data)
    }
}
