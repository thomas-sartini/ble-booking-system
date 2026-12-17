import Foundation
import Observation
import SharedLogic

@MainActor
@Observable
final class TerminalViewModel {
    enum Operation {
        case checkIn(Booking)
        case checkOut(Booking)
        case recover

        var title: LocalizedStringResource {
            switch self {
            case .checkIn: "booking_check_in"
            case .checkOut: "booking_check_out"
            case .recover: "pending_operation_action"
            }
        }
    }

    private let core: MobileCoreApi
    private let bookingID: String
    private let terminal: Terminal

    private(set) var operation: Operation?
    private(set) var isLoading = false
    private(set) var isRunning = false
    private(set) var message: MessageData?

    init(core: MobileCoreApi, bookingID: String, terminal: DiscoveredTerminal) {
        self.core = core
        self.bookingID = bookingID
        self.terminal = Terminal(deviceRef: terminal.id.uuidString, name: terminal.name)
    }

    func load() async {
        guard !isLoading, !isRunning else { return }
        isLoading = true
        operation = nil
        message = nil
        defer { isLoading = false }

        do {
            let pending = try await core.getPendingOperationInfo()
            try Task.checkCancellation()
            if let pending {
                if String(pending.bookingId) == bookingID {
                    operation = .recover
                } else {
                    message = MessageData(text: String(localized: "terminal_action_unknown"), type: .warning)
                }
                return
            }

            let bookings = try await core.getActiveBookings()
            try Task.checkCancellation()
            guard let booking = bookings.first(where: { $0.id == bookingID }),
                  booking.status == .booked || booking.status == .checkedIn else {
                showError("ticket_booking_unavailable")
                return
            }
            operation = booking.status == .checkedIn ? .checkOut(booking) : .checkIn(booking)
        } catch {
            if !Task.isCancelled { showFailure(error) }
        }
    }

    func connect() async {
        guard let operation, !isLoading, !isRunning else { return }
        isRunning = true
        message = nil
        defer { isRunning = false }

        do {
            let result: BleAccessResult
            switch operation {
            case .checkIn(let booking):
                result = try await core.checkIn(booking: booking, terminal: terminal)
            case .checkOut(let booking):
                result = try await core.checkOut(booking: booking, terminal: terminal)
            case .recover:
                result = try await core.recoverPendingOperation(terminal: terminal)
            }

            switch result.status {
            case .completed:
                message = MessageData(text: String(localized: "terminal_action_completed"))
                if case .checkIn(let booking) = operation {
                    self.operation = .checkOut(booking.doCopy(
                        id: booking.id, resourceId: booking.resourceId, startTime: booking.startTime,
                        endTime: booking.endTime, status: .checkedIn,
                        resourceName: booking.resourceName, resourcePosition: booking.resourcePosition
                    ))
                } else {
                    self.operation = nil
                }
            case .retryable:
                self.operation = .recover
                message = MessageData(text: String(localized: "ticket_storage_retry"), type: .warning)
            case .outcomeUnknown:
                self.operation = .recover
                message = MessageData(text: String(localized: "terminal_action_unknown"), type: .warning)
            default:
                self.operation = nil
                showError("ticket_failed")
            }
        } catch {
            if !Task.isCancelled {
                if Self.isPendingOperation(error) {
                    self.operation = nil
                }
                showFailure(error)
            }
        }
    }

    private func showError(_ resource: LocalizedStringResource) {
        message = MessageData(text: String(localized: resource), type: .error)
    }

    private func showFailure(_ error: Error) {
        if Self.isPendingOperation(error) {
            message = MessageData(text: String(localized: "terminal_action_unknown"), type: .warning)
        } else {
            showError(Self.errorMessage(error))
        }
    }

    private static func isPendingOperation(_ error: Error) -> Bool {
        (kotlinError(error) as? BleAccessException)?.reason == .pendingOperation
    }

    private static func kotlinError(_ error: Error) -> Any? {
        (error as NSError).userInfo["KotlinException"]
    }

    private static func errorMessage(_ error: Error) -> LocalizedStringResource {
        switch kotlinError(error) {
        case let connection as BleConnectionException:
            switch connection.reason {
            case .unavailable, .permissionDenied:
                return "terminal_bluetooth_unavailable"
            case .deviceNotFound, .connectionFailed, .gattDiscoveryFailed, .serviceNotFound,
                 .psmDiscoveryFailed, .invalidPsm, .channelOpenFailed, .disconnected:
                return "terminal_unreachable"
            case .psmDiscoveryTimeout, .l2capConnectTimeout, .tlsHandshakeTimeout, .timeout,
                 .sessionSetupTimeout, .messageReadTimeout, .messageWriteTimeout, .helloTimeout,
                 .updateTimeout, .authRequestTimeout:
                return "terminal_connection_timed_out"
            case .unsupportedSecurityProfile, .tlsHandshakeFailed, .terminalAuthenticationFailed:
                return "terminal_security_failed"
            case .terminalRejectedUpdate, .terminalRejectedAuthRequest, .terminalRejectedProof:
                return "terminal_action_rejected"
            case .doorOpen:
                return "terminal_door_open"
            default:
                return "terminal_secure_connection_failed"
            }
        case let access as BleAccessException:
            switch access.reason {
            case .deviceRevoked: return "ticket_device"
            case .bookingNotActive: return "ticket_booking_unavailable"
            case .outsideCheckinWindow: return "ticket_outside_window"
            case .noTerminal: return "ticket_no_terminal"
            case .ticketExpired: return "ticket_expired"
            case .invalidTicketResponse: return "ticket_invalid_response"
            case .notConfigured: return "ticket_unavailable"
            case .notImplemented: return "ticket_not_implemented"
            case .pendingOperation: return "terminal_action_unknown"
            default: return "ticket_failed"
            }
        default:
            if CoreErrorMessages.code(for: error) == .notFound {
                return "ticket_booking_unavailable"
            }
            return CoreErrorMessages.resource(for: error, fallback: "ticket_failed")
        }
    }
}
