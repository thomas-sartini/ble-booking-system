This is a Kotlin Multiplatform project targeting Android, iOS.

* [/iosApp](./iosApp/iosApp) contains an iOS application. Even if you’re sharing your UI with Compose Multiplatform,
  you need this entry point for your iOS app. This is also where you should add SwiftUI code for your project.

* [/sharedLogic](./sharedLogic/src) is for the code that will be shared between app targets in the project.
  The most important subfolder is [commonMain](./sharedLogic/src/commonMain/kotlin). If preferred, you
  can add code to the platform-specific folders here too.

* [/sharedUI](./sharedUI/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
  - [commonMain](./sharedUI/src/commonMain/kotlin) is for code that’s common for all targets.
  - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
    For example, if you want to use Apple’s CoreCrypto for the iOS part of your Kotlin app,
    the [iosMain](./sharedUI/src/iosMain/kotlin) folder would be the right place for such calls.
    Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./sharedUI/src/jvmMain/kotlin)
    folder is the appropriate location.

### Running the apps

Use the run configurations provided by the run widget in your IDE's toolbar. You can also use these commands and options:

- Android app: `./gradlew :androidApp:assembleDebug`
- iOS app: open the [/iosApp](./iosApp) directory in Xcode and run it from there.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Android host tests (including shared tests): `./gradlew :sharedLogic:testAndroidHostTest`
- iOS tests: `./gradlew :sharedLogic:iosSimulatorArm64Test`

### Shared device identity

The shared core owns registration, reuse, revocation recovery and per-user identity metadata.
Native applications supply platform dependencies and the device model/name once through the factory:

```kotlin
val core = MobileCoreFactory.create(
    secureStorage = secureStorage,
    deviceKeyProvider = deviceKeyProvider,
    deviceName = deviceName
)
core.login(identifier, password) // The core prepares the device identity automatically.
// On app restart, core.restoreSession() also checks/prepares the identity.
```

Responsibilities are separated inside the core:

- `ServiceFacade` delegates the public application operations.
- `SessionService` coordinates login, logout and restoration. Once authentication succeeds,
  it obtains the user from `GET /users/me` and asks `DeviceService` to prepare that user's identity.
- `DeviceService` owns the lifecycle decisions and backend requests: it checks `GET /devices`,
  decides whether to reuse or replace an identity, and registers through `POST /devices` when needed.
  It consumes public key information from the manager without generating, encoding or signing keys.
- `DeviceKeyManager` owns only local key operations and identity references: `getPublicKey`,
  `generateKeyPair`, `saveIdentity`, `getStoredIdentity` and `sign`. It handles aliases, public key
  encoding/identifiers, signature validation and local persistence. It has no backend/service dependency.
- The native `DeviceKeyProvider` only performs platform key operations; it does not decide when
  registration or signing happens. `SecureStorage` only persists values supplied by the core.

There is no `DeviceRegistry` interface: `DeviceService` uses the existing `ApiClient` directly.
Lifecycle tests cover the service with a mocked backend; manager tests require only a fake native
provider and in-memory secure storage.

Identity preparation and raw signing are not exposed by `MobileCoreApi`. Native code neither
selects a user/key alias nor orchestrates cryptographic steps. The existing resource-access
operations remain the public boundary; their unfinished BLE/ticket implementation is separate work.

Logout preserves per-user keys and metadata. Session transitions and identity preparation are
serialized to prevent account switches from changing credentials during registration. Re-entering
the same account reuses an active registration; a revoked or missing registration is replaced.
Temporary backend, storage or keystore failures are reported without treating them as revocation.
If preparation fails after successful authentication, credentials are retained: `restoreSession`
can retry, returning `Failed` while preparation fails and `Authenticated` once it succeeds.

The provider contract uses non-exportable P-256 private keys, 65-byte uncompressed SEC1 public
keys and SHA-256/ECDSA signatures in raw `r || s` format. Native key operations and their injection
in Android/iOS belong to **T-117**. The original factory overload remains available for the current
native apps; it supports authentication/bookings without preparing a device identity.
No production fake or software private-key fallback is supplied.

Shared tests use a fake provider and mocked backend, including the real factory/HTTP client path.
Run `./gradlew :sharedLogic:testAndroidHostTest :androidApp:compileDebugKotlin` to verify them and
the Android integration. The native API and iOS preview require no device-lifecycle methods.
Compiling Swift and running iOS tests requires macOS/Xcode.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)…
