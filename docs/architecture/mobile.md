# Mobile Architecture

The mobile app is the user's key to the compartment. It shows the active bookings, performs check-in and check-out at the door terminal, and carries signed messages between the terminal and the backend. The [architecture overview](overview.md) explains how it fits into the system.

Logic that must behave the same on every phone is written once, in a Kotlin Multiplatform core. The user interface and everything that depends on the operating system stay native.

We chose Kotlin Multiplatform for three reasons:

- **One implementation of the security logic.** The access protocol, the receipt checks and the recovery must behave the same on Android and iOS. They are written and tested once, in the shared core.
- **Native access where it matters.** BLE over L2CAP, the Android Keystore, the Secure Enclave and the user interface need the platform APIs. Kotlin Multiplatform leaves them native instead of hiding them behind a cross-platform layer.
- **One language on Android.** The Android app and the shared core are both written in Kotlin.

The first half of this document describes how the app is built: its [structure](#structure), its [interfaces](#interfaces) and the [communication with the backend](#backend-communication). The second half describes how it works: the [main flows](#main-flows) and the [screens](#screens). The [tests](#tests) cover both.

## Structure

```mermaid
flowchart TB
    ui["<b>Native UI</b><br/>Screens and view models"]

    subgraph core["Shared core"]
        api["<b>MobileCoreApi</b>"]
        features["<b>Features</b><br/>Session, device, booking, user, terminal"]
        http["<b>HTTP client</b>"]
        ble["<b>BLE session</b>"]
    end

    subgraph adapters["Native adapters"]
        bleAdapter["<b>BLE connection</b>"]
        storage["<b>Secure storage</b><br/><b>and device key</b>"]
    end

    backend(["Backend"])
    terminal(["Door terminal"])

    ui --> core
    api --> features
    features --> http
    features --> ble
    features ---> storage
    ble --> bleAdapter
    http -->|"HTTPS, REST"| backend
    bleAdapter <-->|"BLE, TLS"| terminal

    classDef native fill:#dbeafe,stroke:#2563eb,color:#1e293b
    classDef shared fill:#dcfce7,stroke:#16a34a,color:#1e293b
    classDef external fill:#f1f5f9,stroke:#64748b,color:#1e293b
    class ui,bleAdapter,storage native
    class api,features,http,ble shared
    class backend,terminal external
    style core fill:transparent,stroke:#16a34a
    style adapters fill:transparent,stroke:#2563eb
```

Blue parts are native and exist once per platform. Green parts are shared by Android and iOS.

### 1. Shared core

Contains the application logic and makes the decisions inside the app.

- Manages the session and renews tokens.
- Registers the phone and requests signatures from its device key.
- Runs the access protocol with the terminal and verifies its receipts.
- Recovers interrupted operations and uploads receipts.

| Package | Responsibility |
|---|---|
| `api` | Public contract for the native apps, and the contracts they implement |
| `feature/session` | Login, logout, session restore and tokens |
| `feature/device` | Device key and its registration |
| `feature/terminal` | Tickets, check-in, check-out, recovery and receipts |
| `feature/booking`, `feature/user` | Active bookings and user profile |
| `communication` | HTTP client with DTOs, and the BLE session |

Code: [`sharedLogic`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile)

### 2. Android app

Provides the Jetpack Compose interface and the Android adapters.

- View models expose an immutable UI state as a `StateFlow`, which the screens display.
- Hilt creates one shared core instance and injects it into the view models.
- [`AndroidMobileCore`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/di/AndroidMobileCore.kt) runs all core calls on a background dispatcher, so storage and key operations never block the interface.

Code: [`androidApp`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile)

### 3. iOS app

Provides the SwiftUI interface and the iOS platform integration.

- Observable view models call the same `MobileCoreApi` as Android.
- [`AppContainer`](../../mobile/iosApp/iosApp/DI/AppContainer.swift) supplies the view models with their dependencies.
- The core is included as the static framework `SharedLogic`.

Code: [`iosApp`](../../mobile/iosApp/iosApp)

## Interfaces

The native app and the core talk to each other through four interfaces, in two directions.

**The app calls the core.** The core implements this interface:

- [`MobileCoreApi`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/api/main/MobileCoreApi.kt) lets the app log in, load bookings, and check in and out.

**The core calls the phone.** In the opposite direction, the core defines what it needs and the native app implements it:

- [`BleManager`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/api/ble/BleManager.kt) lets the core exchange messages with a terminal.
- [`DeviceKeyProvider`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/api/crypto/DeviceKeyProvider.kt) lets the core create the phone's key and sign with it.
- [`SecureStorage`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/api/storage/SecureStorage.kt) lets the core store values encrypted.

The native implementations contain no booking or access rules.

### 1. MobileCoreApi

The only entrance to the core for the screens. [`MobileCoreFactory`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/api/main/MobileCoreFactory.kt) creates it from the native implementations of the other three interfaces and the device name.

| Function | Purpose |
|---|---|
| `checkIn`, `checkOut` | Perform the action at a selected terminal |
| `getPendingOperationInfo`, `recoverPendingOperation` | Find an operation without a known result and resolve it |
| `login`, `logout`, `restoreSession` | Manage the session |
| `requestPasswordReset` | Request a password reset email; the new password is set in the web app |
| `getActiveBookings`, `getUserProfile` | Load data for the screens |
| `previewCheckInTicket` | Diagnostic: request and validate a ticket without using BLE |

Check-in, check-out and recovery return one of three results:

| Result | Meaning |
|---|---|
| `COMPLETED` | The signed receipt of the terminal was verified and stored. |
| `RETRYABLE` | The terminal rejected the attempt before saving it. The same operation can be repeated. |
| `OUTCOME_UNKNOWN` | The terminal may have performed the action. The core must ask it for the result. |

Failures are reported as `MobileCoreException` (session, backend, storage), `BleAccessException` (access rules) or `BleConnectionException` (connection). The apps translate them into messages for the user.

### 2. BleManager

Hides the Bluetooth transport and gives the core a secure channel for JSON messages.

Implementation: [`AndroidBleManager`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ble/connection/AndroidBleManager.kt), [`IosBleManager`](../../mobile/iosApp/iosApp/BLE/Connection/IosBleManager.swift)

Both open the channel in the same four steps:

1. Read the channel number (PSM) from the terminal over GATT.
2. Open an L2CAP channel without pairing.
3. Run the TLS 1.2 handshake and accept only the expected terminal key.
4. Exchange JSON messages as separate records of at most 2048 bytes.

Each step has a timeout. The adapter checks only that a message is valid JSON; its meaning is checked by the core.

| Platform | Bluetooth | TLS |
|---|---|---|
| Android | Android Bluetooth API | Bouncy Castle |
| iOS | Core Bluetooth | OpenSSL, included as a Swift package |

Finding a terminal is not part of this interface: scanning, Bluetooth permissions and the Bluetooth state are handled by the native app alone. The app lists the terminals that advertise the booking service, with their signal strength, and removes those no longer in range. See [advertising and discovery](../specs/ble/advertising-and-discovery.md).

Code: [Android `ble/connection`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ble/connection), [iOS `BLE/Connection`](../../mobile/iosApp/iosApp/BLE/Connection) · Specification: [BLE security](../specs/ble/security.md)

### 3. DeviceKeyProvider

Manages the key that identifies the phone at the door: create, read the public part, sign and delete.

Implementation: [`AndroidDeviceKeyProvider`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/device/AndroidDeviceKeyProvider.kt), [`IosDeviceKeyProvider`](../../mobile/iosApp/iosApp/Device/IosDeviceKeyProvider.swift)

Each user has their own ECDSA P-256 key pair on the phone. The private key cannot be exported. By signing with it, the phone proves to the terminal that the ticket was issued for it.

The key protects the access at the door. A ticket alone is only data and could be copied to another phone. The terminal therefore also asks for a signature, which only the phone holding the key can create. A check-out needs the same key, so only the phone that checked in can finish the booking.

| Platform | Where the key is created |
|---|---|
| Android | In the Android Keystore, backed by StrongBox when the phone offers it |
| iOS | In the Secure Enclave. The Keychain stores only an encrypted reference that this Secure Enclave alone can use. Phones without a Secure Enclave cannot create a key. |

On both platforms, signing does not ask for a fingerprint or PIN.

#### Why it is separate from secure storage

Both use protection provided by the operating system, but they work differently:

| | Secure storage | Device key |
|---|---|---|
| Contains | Data the app must read again, such as the refresh token | A private key the app only needs to use |
| Operation | Returns the decrypted value to the app | Signs the data and returns only the signature |
| Secret in app memory | Yes, while it is used | Never |

If the private key were a value in secure storage, the app would have to load it into memory for every signature. Malicious code in the app could then copy it and use it on another phone. The Android Keystore and the Secure Enclave sign on behalf of the app instead, inside a secure hardware component. The key itself is never handed out.

The reverse does not work either: the refresh token must be sent to the backend, so the app has to be able to read it.

### 4. SecureStorage

Saves, reads and removes encrypted values that must survive an app restart.

Implementation: [`AndroidSecureStorage`](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/storage/AndroidSecureStorage.kt), [`IosSecureStorage`](../../mobile/iosApp/iosApp/storage/IosSecureStorage.swift)

| Platform | Implementation |
|---|---|
| Android | One file per value, encrypted with AES-256-GCM. The encryption key is in the Android Keystore, and the files are excluded from backups. |
| iOS | Keychain entries that are readable only while the phone is unlocked and never move to another device. |

Besides the refresh token, the core stores what it needs to continue after a lost connection or an app restart:

- the reference to the registered device key,
- the operation in progress,
- receipts that still have to be uploaded,
- the terminal key belonging to a checked-in booking,
- the latest signed update for each terminal.

Check-in tickets are never stored. The device key is kept separately by the `DeviceKeyProvider`.

Swift implements the storage through `NativeStorageDelegate`, which returns errors as values. `NativeSecureStorageAdapter` converts them into exceptions for the core.

## Backend communication

The core calls the backend directly with its own HTTP client, so the native apps are not involved.

The client is built with Ktor, an HTTP client for Kotlin Multiplatform. The request code is written once in the core, and each platform only supplies its network engine: OkHttp on Android, Darwin on iOS. JSON is converted with kotlinx.serialization. Ktor's bearer authentication adds the access token to every request and renews it after a `401`, as described in [session and tokens](#1-session-and-tokens).

[DTOs](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/communication/networking/dto) describe the JSON exchanged with the backend and stay inside the core. The services convert them into app models such as `Booking` and `UserProfile`, so a change in the REST format does not reach the screens.

| Area | Request | Response |
|---|---|---|
| Login and tokens | `LoginRequestDto`, `RefreshTokenRequestDto`, `LogoutRequestDto`, `PasswordResetRequestDto` | `LoginResponseDto`, `RefreshTokenResponseDto` |
| User and bookings | – | `UserProfileResponseDto`, `BookingDto` |
| Devices | `RegisterDeviceRequestDto` | `DeviceDto` |
| Tickets | `IssueTicketRequest` | `TicketResponse` with `TicketTerminal` |
| Receipts | `ReceiptUploadRequestDto` | `ReceiptUploadResponseDto` |

The endpoints are described in the [REST API](../specs/api/rest-api.md).

## Main flows

The flows run in the shared core and use the interfaces above. They are listed in the order in which a user goes through them.

### 1. Session and tokens

| Credential | Storage | Use |
|---|---|---|
| Password | Never stored | Sent once at login |
| Access token | Memory only | Authenticates backend requests |
| Refresh token | Secure storage | Obtains a new pair of tokens |

```mermaid
sequenceDiagram
    participant Core as Shared core
    participant Storage as Secure storage
    participant Backend

    Core->>Backend: Request with access token
    Backend-->>Core: 401 Unauthorized
    Core->>Storage: Read refresh token
    Core->>Backend: POST /auth/refresh
    alt Refresh token valid
        Backend-->>Core: New access and refresh token
        Core->>Storage: Replace refresh token
        Core->>Backend: Repeat request
    else Refresh token rejected
        Backend-->>Core: 401 Unauthorized
        Core->>Storage: Delete refresh token
        Note over Core: User must log in again
    end
```

- **Renewal** is automatic and invisible to the native apps. A network or server error does not end the session.
- **App start:** `restoreSession` uses the stored refresh token, so the user does not have to log in again.
- **Logout** first revokes the session on the backend and then deletes the tokens. If the backend cannot be reached, the tokens are kept and the user sees an error.
- **Account changes** wait until a running check-in or check-out has finished.

Code: [`feature/session`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/session), [`HttpClientFactory`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/communication/networking/HttpClientFactory.kt)

### 2. Device registration

After login and session restore, the core prepares the key:

```mermaid
sequenceDiagram
    participant Core as Shared core
    participant Key as Device key
    participant Storage as Secure storage
    participant Backend

    Core->>Backend: GET /devices
    Backend-->>Core: Registered devices of the user
    Core->>Key: Read public key
    alt Key registered and active
        Core->>Storage: Save device identity
    else Key not registered or revoked
        opt No key, key revoked or registration missing
            Core->>Key: Create new key pair
            Key-->>Core: Public key
        end
        Core->>Backend: POST /devices with public key
        Backend-->>Core: New device
        Core->>Storage: Save device identity
    end
```

1. It loads the user's registered devices from the backend.
2. If the local key is registered and active, the core reuses it.
3. Otherwise it registers the public key. A key that was revoked, or whose registration has disappeared, is replaced first.

The key survives logout, so the same user keeps the same device registration.

Code: [`feature/device`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/device)

### 3. Check-in and check-out

[`AccessManager`](../../mobile/sharedLogic/src/commonMain/kotlin/ch/hslu/blebooking/mobile/feature/terminal/access/AccessManager.kt) controls both actions:

1. **Prepare.** For a check-in, request a ticket from the backend, validate it and keep the terminal key it contains. A check-out uses the key kept at check-in and needs no ticket.
2. **Connect** and confirm that this is the expected terminal. If a signed update for it is stored, deliver it.
3. **Request** the check-in or check-out. The terminal answers with a challenge.
4. **Save** the operation ID in secure storage.
5. **Prove** the identity of the phone by signing the challenge with the device key.
6. **Verify** the signed receipt, store it and report the result to the user.
7. **Synchronize.** Upload the receipt to the backend. In the same connection, collect waiting receipts of other users from the terminal and bring back the signed update from the backend.

The operation is saved before the proof is sent, because from that moment the terminal may act. If the connection then drops, the core does not repeat the action: it asks the terminal for the result on the next connection.

A failed upload does not change the result at the door. The receipt stays in secure storage and is sent again later.

The complete flow, with every message between app, terminal and backend, is described in the [BLE protocol](../specs/ble/protocol.md) and in [recovery and synchronization](../specs/ble/recovery-and-sync.md).

## Screens

| Screen | Purpose |
|---|---|
| Login | Sign in with email and password |
| Forgot password | Request a reset link by email |
| Home | Greeting, Bluetooth state and logout. Shows the bookings ready for check-in or check-out, and an operation that still has to be resolved. |
| Bookings | All active bookings |
| Scanning | Nearby terminals with their signal strength |
| Terminal | Details and signal of the selected terminal, and the action: check in, check out or resolve the pending operation. |

While the session is being restored, the app shows a loading indicator. If this fails, the user can retry.

The user starts from a booking, selects the terminal and performs the action. The button appears from 10 minutes before the start until 10 minutes before the end of a booking, and for every booking that is checked in. This only guides the user: the backend and the terminal decide.

Code: [Android screens](../../mobile/androidApp/src/main/kotlin/ch/hslu/blebooking/mobile/ui/screens), [iOS screens](../../mobile/iosApp/iosApp/UI/Screens)

## Tests

| Level | What is tested | Location |
|---|---|---|
| Shared core | Tokens, session, device registration, bookings, tickets, access protocol and recovery. The backend, terminal and platform adapters are simulated. | [`commonTest`](../../mobile/sharedLogic/src/commonTest/kotlin/ch/hslu/blebooking/mobile) |
| Android unit | Message records, TLS with the pinned key, terminal discovery, key and signature formats, check-in window and UI state | [`test`](../../mobile/androidApp/src/test/kotlin/ch/hslu/blebooking/mobile) |
| Android device | Secure storage and device key with the real Android Keystore | [`androidTest`](../../mobile/androidApp/src/androidTest/kotlin/ch/hslu/blebooking/mobile) |
| iOS | Secure storage with the Keychain | [`iosAppTests`](../../mobile/iosApp/iosAppTests) |

The complete path over radio needs a phone and a terminal. It covers login, app restart, check-in, check-out and recovery after a lost connection.

The [mobile workflow](../../.github/workflows/mobile.yml) compiles the shared core for every pull request that changes the app.
