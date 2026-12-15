import SwiftUI
import SharedLogic
import UIKit

@main
@MainActor
struct iOSApp: App {
    private let container: AppContainer

    init() {
        let secureStorage = IosSecureStorage.shared
        let api = MobileCoreFactory.shared.create(
            secureStorage: NativeSecureStorageAdapter(delegate: secureStorage),
            deviceKeyProvider: IosDeviceKeyProvider(),
            deviceName: UIDevice.current.model,
            bleManager: IosBleManager(),
            httpClientEngine: nil
        )

        container = AppContainer(mobileCoreApi: api)
    }
    var body: some Scene {
        WindowGroup {
            ContentView(container: container)
        }
    }
}
