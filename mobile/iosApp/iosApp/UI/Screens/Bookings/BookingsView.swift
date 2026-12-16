import SharedLogic
import SwiftUI

@MainActor
struct BookingsView: View {
    let viewModel: BookingsViewModel
    let onRefresh: () -> Void
    let canUseTerminal: Bool
    let onFindTerminal: (String) -> Void

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                BookingsFeedback(state: viewModel.state, onRetry: onRefresh)

                if case .ready(let bookings) = viewModel.state {
                    TimelineView(.periodic(from: .now, by: 15)) { context in
                        ForEach(bookings, id: \.id) { booking in
                            BookingCard(
                                booking: booking, terminalActionEnabled: canUseTerminal,
                                onFindTerminal: BookingAccess.isAvailable(booking, at: context.date)
                                    ? { onFindTerminal(booking.id) } : nil
                            )
                        }
                    }
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
        }
        .background(BLETheme.background.ignoresSafeArea())
        .navigationTitle(Text("bookings_title"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(action: onRefresh) {
                    Label("bookings_refresh", systemImage: "arrow.clockwise")
                }
                .disabled(viewModel.isLoading)
            }
        }
        .refreshable { await viewModel.loadBookings() }
    }
}
