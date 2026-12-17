import Foundation
import SharedLogic
import XCTest
@testable import Mobile

final class ForgotPasswordViewModelTests: XCTestCase {
    @MainActor
    func testTrimsEmailAndPreventsResubmissionAfterConfirmation() async {
        var submittedAddresses: [String] = []
        let model = ForgotPasswordViewModel { submittedAddresses.append($0) }

        await model.requestReset(email: " \n ")
        XCTAssertEqual(model.state, .idle)
        XCTAssertTrue(submittedAddresses.isEmpty)

        await model.requestReset(email: "  user@example.com\n")
        XCTAssertEqual(model.state, .sent)

        await model.requestReset(email: "user@example.com")
        XCTAssertEqual(submittedAddresses, ["user@example.com"])
    }

    @MainActor
    func testShowsRateLimitAndAllowsRetry() async {
        var attempts = 0
        let model = ForgotPasswordViewModel { _ in
            attempts += 1
            if attempts == 1 {
                let error = MobileCoreException(code: .tooManyRequests, message: "Server detail", cause: nil)
                throw NSError(domain: "Kotlin", code: 0, userInfo: ["KotlinException": error])
            }
        }

        await model.requestReset(email: "user@example.com")
        XCTAssertEqual(model.state, .failed(.rateLimited))

        await model.requestReset(email: "user@example.com")
        XCTAssertEqual(model.state, .sent)
        XCTAssertEqual(attempts, 2)
    }

    @MainActor
    func testCancellationReturnsToIdle() async {
        let model = ForgotPasswordViewModel { _ in throw CancellationError() }

        await model.requestReset(email: "user@example.com")

        XCTAssertEqual(model.state, .idle)
    }
}
