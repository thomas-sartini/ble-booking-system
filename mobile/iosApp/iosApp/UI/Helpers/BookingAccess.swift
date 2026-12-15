import Foundation
import SharedLogic

enum BookingAccess {
    static func isAvailable(_ booking: Booking, at date: Date) -> Bool {
        switch booking.status {
        case .checkedIn:
            return true
        case .booked:
            let now = floor(date.timeIntervalSince1970)
            let offset = 10 * 60.0
            return now >= Double(booking.startTime.epochSeconds) - offset &&
                now <= Double(booking.endTime.epochSeconds) - offset
        default:
            return false
        }
    }
}
