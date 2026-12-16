import SwiftUI

@MainActor
struct ForgotPasswordView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var viewModel: ForgotPasswordViewModel
    @State private var email = ""
    @State private var submittedEmail: String?
    @FocusState private var emailFocused: Bool

    init(viewModel: ForgotPasswordViewModel) {
        _viewModel = State(initialValue: viewModel)
    }

    private var isSending: Bool {
        submittedEmail != nil || viewModel.state == .sending
    }

    private var canSubmit: Bool {
        !email.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !isSending
    }

    var body: some View {
        Form {
            if viewModel.state == .sent {
                confirmation
            } else {
                requestForm
            }
        }
        .formStyle(.grouped)
        .scrollContentBackground(.hidden)
        .background(BLETheme.background)
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("login_forgot")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .task(id: submittedEmail) {
            guard let submittedEmail else { return }
            await viewModel.requestReset(email: submittedEmail)
            self.submittedEmail = nil
        }
    }

    @ViewBuilder
    private var requestForm: some View {
        Section {
            Text("forgot_password_description")
                .foregroundStyle(BLETheme.secondaryText)
        }
        .listRowBackground(Color.clear)

        Section {
            TextField("login_email_hint", text: $email)
                .keyboardType(.emailAddress)
                .textContentType(.emailAddress)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.done)
                .focused($emailFocused)
                .accessibilityLabel(Text("login_email"))
                .disabled(isSending)
                .onSubmit(submit)
                .padding(.vertical, 4)
        }
        .listRowBackground(BLETheme.surface)

        if case .failed(let failure) = viewModel.state {
            Section {
                Message(text: String(localized: failure.message), type: .error)
            }
            .listRowInsets(EdgeInsets())
            .listRowBackground(Color.clear)
        }

        Section {
            Button(action: submit) {
                HStack(spacing: 12) {
                    if isSending {
                        ProgressView()
                            .tint(BLETheme.onAccent)
                    }
                    Text(isSending ? "forgot_password_sending" : "forgot_password_send")
                }
            }
            .buttonStyle(BLEPrimaryButtonStyle())
            .disabled(!canSubmit)
        }
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)
    }

    @ViewBuilder
    private var confirmation: some View {
        Section {
            Message(
                text: String(localized: "forgot_password_check_email"),
                type: .success,
                description: String(localized: "forgot_password_confirmation")
            )
        }
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)

        Section {
            Button("forgot_password_back_to_sign_in") { dismiss() }
                .buttonStyle(BLEPrimaryButtonStyle())
        }
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)
    }

    private func submit() {
        guard canSubmit else { return }
        emailFocused = false
        submittedEmail = email
    }
}

#Preview {
    NavigationStack {
        ForgotPasswordView(viewModel: ForgotPasswordViewModel(sendResetRequest: { _ in }))
    }
}
