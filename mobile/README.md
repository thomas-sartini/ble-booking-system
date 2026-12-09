This is a Kotlin Multiplatform project targeting Android, iOS.

* [/iosApp](./iosApp/iosApp) contains an iOS application. Even if youÃ¢â‚¬â„¢re sharing your UI with Compose Multiplatform,
  you need this entry point for your iOS app. This is also where you should add SwiftUI code for your project.

* [/sharedLogic](./sharedLogic/src) is for the code that will be shared between app targets in the project.
  The most important subfolder is [commonMain](./sharedLogic/src/commonMain/kotlin). If preferred, you
  can add code to the platform-specific folders here too.

* [/sharedUI](./sharedUI/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
  - [commonMain](./sharedUI/src/commonMain/kotlin) is for code thatÃ¢â‚¬â„¢s common for all targets.
  - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
    For example, if you want to use AppleÃ¢â‚¬â„¢s CoreCrypto for the iOS part of your Kotlin app,
    the [iosMain](./sharedUI/src/iosMain/kotlin) folder would be the right place for such calls.
    Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./sharedUI/src/jvmMain/kotlin)
    folder is the appropriate location.

### Running the apps

Use the run configurations provided by the run widget in your IDE's toolbar. You can also use these commands and options:

- Android app: `./gradlew :androidApp:assembleDebug`
- iOS app: open the [/iosApp](./iosApp) directory in Xcode and run it from there.

### Building the mobile core

Run `./gradlew :sharedLogic:compileAndroidMain :androidApp:compileDebugKotlin`.
Building the Swift application requires macOS and Xcode.

### Shared device identity

The shared core owns registration, reuse, revocation recovery and per-user identity metadata.
Native applications supply platform dependencies and the device model/name once through the factory:

```kotlin
val core = MobileCoreFactory.create(
    secureStorage = secureStorage,
    deviceKeyProvider = deviceKeyProvider,
    deviceName = deviceName,
    bleManager = bleManager
)
core.login(identifier, password) // The core prepares the device identity automatically.
// On app restart, core.restoreSession() also checks/prepares the identity.
```

Responsibilities are separated inside the core:

- `ServiceFacade` delegates the public application operations.
- `SessionService` coordinates login, logout and restoration. Once authentication succeeds,
  it obtains the user from `GET /users/me` and asks `DeviceManager` to prepare that user's identity.
- `DeviceManager` owns the lifecycle decisions and backend requests: it checks `GET /devices`,
  decides whether to reuse or replace an identity, and registers through `POST /devices` when needed.
  It consumes public key information from the manager without generating, encoding or signing keys.
- `DeviceKeyManager` owns only local key operations and identity references: `getPublicKey`,
  `generateKeyPair`, `saveIdentity`, `getStoredIdentity` and `sign`. It handles aliases, public key
  encoding/identifiers, signature validation and local persistence. It has no backend/service dependency.
- The native `DeviceKeyProvider` only performs platform key operations; it does not decide when
  registration or signing happens. `SecureStorage` only persists values supplied by the core.

There is no `DeviceRegistry` interface: `DeviceManager` uses the existing `ApiClient` directly.

Identity preparation and raw signing are not exposed by `MobileCoreApi`. Native code neither
selects a user/key alias nor orchestrates cryptographic steps. The existing resource-access
operations remain the public boundary. The iOS-only factory overload currently throws
`NotImplementedError` until iOS supplies device-key and BLE adapters.

Logout preserves per-user keys and metadata. Session transitions and identity preparation are
serialized to prevent account switches from changing credentials during registration. Re-entering
the same account reuses an active registration; a revoked or missing registration is replaced.
Temporary backend, storage or keystore failures are reported without treating them as revocation.
If preparation fails after successful authentication, credentials are retained: `restoreSession`
can retry, returning `Failed` while preparation fails and `Authenticated` once it succeeds.

The provider contract uses non-exportable P-256 private keys, 65-byte uncompressed SEC1 public
keys and SHA-256/ECDSA signatures in raw `r || s` format. Native key operations and their injection
in Android/iOS belong to **T-117**.
No production fake or software private-key fallback is supplied.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)Ã¢â‚¬Â¦


### Android native architecture

Hilt provides a single MobileCoreApi through AndroidMobileCore. All suspend entry points
run on Dispatchers.IO, including synchronous storage and Keystore calls reached from the core.
AndroidBleManager continues to marshal native connection state and callbacks onto the main thread.

AndroidSecureStorage uses AtomicFile for individual encrypted values. Existing filenames,
AES-GCM encoding and Keystore aliases are preserved. AtomicFile provides per-file recovery,
not a transaction across tokens, operation markers and receipt indexes.

Login and home expose immutable StateFlow UI states. Screens collect them with lifecycle awareness
and handle navigation from successful authentication state. Errors use Android string resources.
The home screen exposes independent retries for profile and pending-operation loading.

TerminalDiscoveryFactory creates a separate scanner and discovery manager for each ViewModel.
The ViewModel supplies its scope and closes discovery in onCleared. Terminal UI phases are
explicit, and exception-to-message mapping lives separately from operation orchestration.

The connection path remains GATT PSM discovery, L2CAP CoC, TLS and JSON record exchange.
Protocol construction, framing, ordering, cryptographic parameters and timeouts are unchanged.
Native transport code serializes callbacks on the main thread. The shared BLE session receives
them through channels and serializes writes with a mutex.

Compile without running tests using
`./gradlew :sharedLogic:compileAndroidMain :androidApp:compileDebugKotlin`.
Device verification should cover login, application restart, check-in, check-out and recovery
after connection loss. Compilation alone does not verify radio or terminal behavior.
