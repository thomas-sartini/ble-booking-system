import Foundation
import SharedLogic

enum TerminalRecords {
    static let separator: UInt8 = 0x1E
    static let lineFeed: UInt8 = 0x0A
    static let limit = Int(TerminalBleProfile.shared.MAX_MESSAGE_BYTES)

    static func frame(_ json: String) -> Data? {
        guard json.utf8.count <= limit else { return nil }
        let body = Data(json.utf8)
        guard validate(body) != nil else { return nil }
        var record = Data([separator])
        record.append(body)
        record.append(lineFeed)
        return record
    }

    static func validate(_ body: Data) -> String? {
        guard body.count <= limit,
              !body.starts(with: [0xEF, 0xBB, 0xBF]),
              !body.contains(where: { $0 < 0x20 && $0 != 0x09 }),
              let json = String(data: body, encoding: .utf8),
              !hasTrailingComma(body),
              (try? JSONSerialization.jsonObject(with: body)) is [String: Any] else { return nil }
        return json
    }

    // Foundation accepts trailing commas. Reject them outside quoted JSON strings.
    private static func hasTrailingComma(_ body: Data) -> Bool {
        var quoted = false
        var escaped = false
        var previous: UInt8?
        for byte in body {
            if quoted {
                if escaped {
                    escaped = false
                } else if byte == 0x5C {
                    escaped = true
                } else if byte == 0x22 {
                    quoted = false
                }
            } else if byte != 0x20 && byte != 0x09 {
                if (byte == 0x7D || byte == 0x5D) && previous == 0x2C { return true }
                quoted = byte == 0x22
                previous = byte
            }
        }
        return false
    }
}
