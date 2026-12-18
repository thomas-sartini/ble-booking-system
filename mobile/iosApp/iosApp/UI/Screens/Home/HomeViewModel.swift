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

    func refresh() async {
        errorMessage = nil
        async let profile: Void = loadUserProfile(forceReload: true)
        async let pending: Void = loadPendingOperation()
        await bookingsViewModel.loadBookings(showLoading: false)
        _ = await (profile, pending)
    }

    func loadUserProfile(forceReload: Bool = false) async {
        guard forceReload || userProfile == nil,
              !isLoadingProfile, !isLoading, !didLogout, !Task.isCancelled else { return }
        profileError = nil
        isLoadingProfile = true
        defer { isLoadingProfile = false }

        do {
            let profile = try await mobileCoreApi.getUserProfile()
            guard !Task.isCancelled else { return }
            userProfile = profile
        } catch {
            if !Task.isCancelled {
                profileError = String(localized: CoreErrorMessages.resource(
                    for: error, fallback: "home_profile_error"
                ))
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
                pendingError = String(localized: CoreErrorMessages.resource(
                    for: error, fallback: "home_pending_error"
                ))
            }
        }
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

                self.errorMessage = String(localized: CoreErrorMessages.resource(
                    for: error, fallback: "logout_error"
                ))
            }
        }
    }

    func cancelLogout() {
        logoutTask?.cancel()
    }
}
