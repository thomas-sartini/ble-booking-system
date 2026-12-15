import Foundation
import Observation
import SharedLogic

@MainActor
@Observable
final class HomeViewModel {
    let mobileCoreApi: MobileCoreApi
    @ObservationIgnored private var logoutTask: Task<Void, Never>?

    private(set) var isLoading = false
    private(set) var isLoadingProfile = false
    private(set) var errorMessage: String?
    private(set) var profileError: String?
    private(set) var pendingError: String?
    private(set) var isLoadingPending = true
    private(set) var pendingOperation: PendingOperationInfo?
    @ObservationIgnored private var pendingRequestInFlight = false
    private(set) var didLogout = false

    private(set) var userProfile: UserProfile?
    let bookingsViewModel: BookingsViewModel

    init(mobileCoreApi: MobileCoreApi, userProfile: UserProfile? = nil) {
        self.mobileCoreApi = mobileCoreApi
        self.userProfile = userProfile
        self.bookingsViewModel = BookingsViewModel(mobileCoreApi: mobileCoreApi)
    }

    func loadUserProfile() async {
        guard userProfile == nil, !isLoadingProfile, !isLoading, !Task.isCancelled else { return }
        profileError = nil
        isLoadingProfile = true
        defer { isLoadingProfile = false }

        do {
            let profile = try await mobileCoreApi.getUserProfile()
            guard !Task.isCancelled else { return }
            userProfile = profile
        } catch {
            if !Task.isCancelled {
                profileError = Self.loadError(error, fallback: "home_profile_error")
            }
        }
    }

    func loadPendingOperation() async {
        guard !pendingRequestInFlight, !isLoading, !didLogout, !Task.isCancelled else { return }
        pendingRequestInFlight = true
        isLoadingPending = true
        pendingError = nil
        defer {
            pendingRequestInFlight = false
            isLoadingPending = false
        }

        do {
            let pending = try await mobileCoreApi.getPendingOperationInfo()
            try Task.checkCancellation()
            pendingOperation = pending
        } catch {
            if !Task.isCancelled {
                pendingError = Self.loadError(error, fallback: "home_pending_error")
            }
        }
    }

    private static func loadError(_ error: Error, fallback: LocalizedStringResource) -> String {
        let exception = (error as NSError).userInfo["KotlinException"] as? MobileCoreException
        return exception?.code == .unauthorized
            ? String(localized: "bookings_session_expired")
            : String(localized: fallback)
    }

    func logout() {
        guard !isLoading, !isLoadingProfile, !isLoadingPending, !bookingsViewModel.isLoading else { return }

        errorMessage = nil
        didLogout = false
        isLoading = true

        logoutTask = Task { [weak self] in
            guard let self else { return }
            defer {
                self.isLoading = false
                self.logoutTask = nil
            }

            do {
                try Task.checkCancellation()
                try await self.mobileCoreApi.logout()
                try Task.checkCancellation()

                self.didLogout = true
            } catch is CancellationError {
                // Task cancelled
            } catch {
                guard !Task.isCancelled else { return }

                let nsError = error as NSError
                let coreError = (error as? MobileCoreException)
                    ?? (nsError.userInfo["KotlinException"] as? MobileCoreException)

                if let backendMessage = coreError?.message, !backendMessage.isEmpty {
                    self.errorMessage = backendMessage
                } else if let codeMessage = coreError?.code.message, !codeMessage.isEmpty {
                    self.errorMessage = codeMessage
                } else if !nsError.localizedDescription.isEmpty,
                          !nsError.localizedDescription.contains("KotlinException error") {
                    self.errorMessage = nsError.localizedDescription
                } else {
                    self.errorMessage = String(localized: "logout_error")
                }
            }
        }
    }

    func cancelLogout() {
        logoutTask?.cancel()
    }
}
