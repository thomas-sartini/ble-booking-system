import Foundation
import SharedLogic

enum CoreErrorMessages {
    static func code(for error: Error) -> MobileCoreErrorCode? {
        let exception = (error as? MobileCoreException)
            ?? ((error as NSError).userInfo["KotlinException"] as? MobileCoreException)
        return exception?.code
    }

    static func resource(for error: Error, fallback: LocalizedStringResource) -> LocalizedStringResource {
        switch code(for: error) {
        case .networkError: "ticket_network"
        case .unauthorized: "bookings_session_expired"
        case .forbidden: "ticket_forbidden"
        case .deviceKeyError: "ticket_device"
        default: fallback
        }
    }
}
