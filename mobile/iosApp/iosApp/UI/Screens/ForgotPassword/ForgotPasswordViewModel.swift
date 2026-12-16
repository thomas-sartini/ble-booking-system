import Foundation
import Observation
import SharedLogic

@MainActor
@Observable
final class ForgotPasswordViewModel {
    enum State: Equatable {
        case idle
        case sending
        case sent
        case failed(Failure)
    }

    enum Failure: Equatable {
        case invalidEmail
        case network
        case rateLimited
        case unavailable

        var message: LocalizedStringResource {
            switch self {
            case .invalidEmail: "forgot_password_invalid_email"
            case .network: "ticket_network"
            case .rateLimited: "forgot_password_rate_limit"
            case .unavailable: "forgot_password_error"
            }
        }
    }

    private let sendResetRequest: (String) async throws -> Void
    private(set) var state: State = .idle

    init(sendResetRequest: @escaping (String) async throws -> Void) {
        self.sendResetRequest = sendResetRequest
    }

    func requestReset(email: String) async {
        let address = email.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !address.isEmpty, state != .sending, state != .sent, !Task.isCancelled else { return }

        state = .sending
        do {
            try await sendResetRequest(address)
            try Task.checkCancellation()
            state = .sent
        } catch is CancellationError {
            state = .idle
        } catch {
            if Task.isCancelled {
                state = .idle
            } else {
                state = .failed(Self.failure(for: error))
            }
        }
    }

    private static func failure(for error: Error) -> Failure {
        let coreError = (error as NSError).userInfo["KotlinException"] as? MobileCoreException
        switch coreError?.code {
        case .validationError: return .invalidEmail
        case .networkError: return .network
        case .tooManyRequests: return .rateLimited
        default: return .unavailable
        }
    }
}
