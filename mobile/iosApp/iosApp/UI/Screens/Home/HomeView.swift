import Foundation
import SharedLogic
import SwiftUI
import UIKit

@MainActor
struct HomeView: View {
    private enum Destination: Hashable {
        case bookings
        case scan(bookingID: String)
        case terminal(bookingID: String, terminal: DiscoveredTerminal)
    }

    let viewModel: HomeViewModel
    var messageData: MessageData? = nil

    @State private var bookingsReload = 0
    @State private var discovery = TerminalDiscoveryManager(scanner: BleScanner())
    @State private var path: [Destination] = []
    @State private var profileReload = 0
    @State private var pendingReload = 0
    @State private var messageDismissed = false
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL

    private var bookingsViewModel: BookingsViewModel { viewModel.bookingsViewModel }

    private var displayName: String {
        guard let profile = viewModel.userProfile else { return "" }
        return "\(profile.firstName) \(profile.lastName)"
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack(path: $path) {
            List {
                VStack(alignment: .leading, spacing: 20) {
                    if let error = viewModel.errorMessage {
                        Message(text: error, type: .error)
                    } else if !messageDismissed, let messageData {
                        Message(text: messageData.text, type: messageData.type)
                    }

                    profileHeader

                    if let error = viewModel.profileError {
                        retryMessage(error) { profileReload += 1 }
                    }

                    pendingFeedback

                    Text("home_title")
                        .font(.largeTitle.bold())
                        .accessibilityAddTraits(.isHeader)

                    BookingsFeedback(state: bookingsViewModel.state, onRetry: reloadBookings, showsEmpty: false)
                        .disabled(viewModel.isLoading)

                    TimelineView(.periodic(from: .now, by: 15)) { context in
                        availableBookings(at: context.date)
                    }

                    Button {
                        path.append(.bookings)
                    } label: {
                        Text("bookings_see_all")
                            .underline()
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(BLETheme.accent)
                            .padding(.vertical, 8)
                    }
                    .frame(maxWidth: .infinity)
                    .disabled(viewModel.isLoading)

                    if viewModel.isLoading {
                        ProgressView()
                            .frame(maxWidth: .infinity)
                    }
                }
                .foregroundStyle(BLETheme.text)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 24)
                .padding(.vertical, 16)
                .buttonStyle(.borderless)
                .listRowInsets(EdgeInsets())
                .listRowSeparator(.hidden)
                .listRowBackground(Color.clear)
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .scrollBounceBehavior(.always, axes: .vertical)
            .refreshable {
                guard !viewModel.isLoading, !viewModel.didLogout else { return }
                messageDismissed = true
                await viewModel.refresh()
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                terminalControls
            }
            .background(BLETheme.background.ignoresSafeArea())
            .navigationTitle(Text("login_brand"))
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(for: Destination.self) { destination in
                switch destination {
                case .bookings:
                    BookingsView(
                        viewModel: bookingsViewModel, onRefresh: reloadBookings,
                        canUseTerminal: canUseTerminal, onFindTerminal: findTerminal
                    )
                case .scan(let bookingID):
                    ScanningView(discovery: discovery) { terminal in
                        path.append(.terminal(bookingID: bookingID, terminal: terminal))
                    }
                case .terminal(let bookingID, let terminal):
                    TerminalView(
                        terminal: terminal, discovery: discovery,
                        core: viewModel.mobileCoreApi, bookingID: bookingID
                    )
                }
            }
            .toolbar {
                AppToolbar(
                    enabled: !viewModel.isLoading && !viewModel.isLoadingProfile && !viewModel.isLoadingPending && !bookingsViewModel.isLoading,
                    onLogout: { viewModel.logout() }
                )
            }
            .task(id: profileReload) { await viewModel.loadUserProfile() }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { discovery.prepare() }
        }
        .task(id: bookingsReload) { await bookingsViewModel.loadBookings() }
        .task(id: pendingReload) { await viewModel.loadPendingOperation() }
        .onChange(of: path) { previous, current in
            if case .terminal = previous.last, previous.count > current.count {
                pendingReload += 1
                reloadBookings()
            }
        }
        .onDisappear { viewModel.cancelLogout() }
    }

    private var canUseTerminal: Bool {
        discovery.availability == .ready && !viewModel.isLoading &&
            !viewModel.isLoadingPending && viewModel.pendingError == nil && viewModel.pendingOperation == nil
    }

    private func findTerminal(_ bookingID: String) {
        guard canUseTerminal else { return }
        path.append(.scan(bookingID: bookingID))
    }

    @ViewBuilder
    private func availableBookings(at date: Date) -> some View {
        if case .ready(let bookings) = bookingsViewModel.state {
            let available = bookings.filter { BookingAccess.isAvailable($0, at: date) }
            if available.isEmpty {
                Text("home_no_checkin_available")
                    .font(.subheadline)
                    .foregroundStyle(BLETheme.secondaryText)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(18)
                    .background(BLETheme.surface, in: RoundedRectangle(cornerRadius: 20))
                    .overlay {
                        RoundedRectangle(cornerRadius: 20)
                            .strokeBorder(BLETheme.cardOutline)
                    }
            } else {
                ForEach(available, id: \.id) { booking in
                    BookingCard(booking: booking, terminalActionEnabled: canUseTerminal) { findTerminal(booking.id) }
                }
            }
        }
    }

    @ViewBuilder
    private var pendingFeedback: some View {
        if viewModel.isLoadingPending {
            ProgressView()
                .accessibilityLabel(Text("pending_operation_loading"))
        } else if let error = viewModel.pendingError {
            retryMessage(error) { pendingReload += 1 }
        } else if let pending = viewModel.pendingOperation {
            VStack(alignment: .leading, spacing: 12) {
                Message(
                    text: String(localized: "pending_operation_title"), type: .warning,
                    description: String(localized: "pending_operation_description")
                )
                Button("pending_operation_action") {
                    path.append(.scan(bookingID: String(pending.bookingId)))
                }
                .buttonStyle(BLEPrimaryButtonStyle())
                .disabled(discovery.availability != .ready || viewModel.isLoading)
            }
        }
    }

    private func retryMessage(_ text: String, retry: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Message(text: text, type: .error)
            Button("session_restore_retry", action: retry)
        }
    }

    private func reloadBookings() {
        guard !bookingsViewModel.isLoading else { return }
        bookingsReload += 1
    }

    private var profileHeader: some View {
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: "person.fill")
                .font(.body.weight(.semibold))
                .foregroundStyle(BLETheme.secondaryText)
                .frame(width: 44, height: 44)
                .background(BLETheme.surfaceVariant, in: Circle())
                .overlay { Circle().strokeBorder(BLETheme.outline.opacity(0.4)) }
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                Text(displayName.isEmpty ? LocalizedStringKey("home_welcome") : LocalizedStringKey("home_welcome_back"))
                    .font(.caption)
                    .foregroundStyle(BLETheme.secondaryText)
                if !displayName.isEmpty {
                    Text(verbatim: displayName)
                        .font(.headline)
                }
            }
            .accessibilityElement(children: .combine)
            .frame(maxWidth: .infinity, alignment: .leading)

            if viewModel.isLoadingProfile {
                ProgressView()
            } else if viewModel.userProfile != nil {
                HStack(spacing: 6) {
                    Circle()
                        .fill(BLETheme.success.text)
                        .frame(width: 7, height: 7)
                        .accessibilityHidden(true)
                    Text("home_status_online")
                        .font(.caption.weight(.medium))
                }
                .foregroundStyle(BLETheme.success.text)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(BLETheme.success.background, in: Capsule())
                .overlay { Capsule().strokeBorder(BLETheme.accent.opacity(0.35)) }
            }
        }
    }

    private var terminalControls: some View {
        VStack(spacing: 10) {
            switch discovery.availability {
            case .ready:
                Label("bluetooth_ready", systemImage: "antenna.radiowaves.left.and.right")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(BLETheme.accent)
            case .permissionRequired:
                Button {
                    discovery.prepare(requestPermission: true)
                } label: {
                    Label("bluetooth_allow", systemImage: "antenna.radiowaves.left.and.right")
                }
                .buttonStyle(BLEPrimaryButtonStyle())
                .disabled(viewModel.isLoading)
            case .permissionDenied:
                bluetoothHint("bluetooth_permission_denied")
                Button("bluetooth_open_settings") {
                    if let settings = URL(string: UIApplication.openSettingsURLString) {
                        openURL(settings)
                    }
                }
                .buttonStyle(BLEPrimaryButtonStyle())
            case .initializing:
                ProgressView("bluetooth_initializing")
                    .font(.subheadline)
            case .poweredOff:
                bluetoothHint("bluetooth_powered_off")
            case .unsupported:
                bluetoothHint("bluetooth_unsupported")
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 12)
        .background(BLETheme.background)
    }

    private func bluetoothHint(_ key: LocalizedStringKey) -> some View {
        Text(key)
            .font(.subheadline)
            .multilineTextAlignment(.center)
            .foregroundStyle(BLETheme.secondaryText)
    }
}

#if DEBUG
#Preview("Home — Light") {
    HomeView(viewModel: HomeViewModel(mobileCoreApi: PreviewMobileCoreApi()))
        .tint(BLETheme.accent)
        .preferredColorScheme(.light)
}

#Preview("Home — Dark") {
    HomeView(viewModel: HomeViewModel(mobileCoreApi: PreviewMobileCoreApi()))
        .tint(BLETheme.accent)
        .preferredColorScheme(.dark)
}
#endif
