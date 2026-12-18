# Mobile app

Android and iOS apps for check-in and check-out at the door terminal, with a shared Kotlin Multiplatform core. Structure, interfaces and flows are described in the [mobile architecture](../docs/architecture/mobile.md).

| Folder | Content |
|---|---|
| [`sharedLogic/`](sharedLogic/src) | Shared core: session, device key registration, bookings, access protocol and recovery |
| [`androidApp/`](androidApp/src) | Jetpack Compose interface and Android adapters |
| [`iosApp/`](iosApp) | SwiftUI interface and iOS adapters |

### Running the apps

- Android app: `./gradlew :androidApp:assembleDebug`, or run `androidApp` from Android Studio. BLE needs a real phone.
- iOS app: open [`iosApp/`](iosApp) in Xcode and run it on an iPhone.

The apps use the hosted backend by default, see [`ApiConfig`](sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/communication/networking/ApiConfig.kt).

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
operations remain the public boundary. Both apps supply these adapters.

Logout preserves per-user keys and metadata. Session transitions and identity preparation are
serialized to prevent account switches from changing credentials during registration. Re-entering
the same account reuses an active registration; a revoked or missing registration is replaced.
Temporary backend, storage or keystore failures are reported without treating them as revocation.
If preparation fails after successful authentication, credentials are retained: `restoreSession`
can retry, returning `Failed` while preparation fails and `Authenticated` once it succeeds.

The provider contract uses non-exportable P-256 private keys, 65-byte uncompressed SEC1 public
keys and SHA-256/ECDSA signatures in raw `r || s` format. The native apps implement the key operations.
No production fake or software private-key fallback is supplied.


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
