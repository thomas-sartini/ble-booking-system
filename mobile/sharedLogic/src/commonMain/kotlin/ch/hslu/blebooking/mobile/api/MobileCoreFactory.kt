package ch.hslu.blebooking.mobile.api

import ch.hslu.blebooking.mobile.application.DeviceService
import ch.hslu.blebooking.mobile.application.ServiceFacade
import ch.hslu.blebooking.mobile.communication.networking.BackendApiClient
import ch.hslu.blebooking.mobile.communication.networking.HttpClientFactory
import ch.hslu.blebooking.mobile.device.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.device.DeviceKeyManager
import ch.hslu.blebooking.mobile.token.TokenManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine

/**
 * Factory responsible for creating and configuring
 * instances of [MobileCoreApi].
 *
 * Assembles all internal Mobile Core components while
 * exposing only the public API to native applications.
 *
 * Native applications must provide a platform-specific
 * implementation of [SecureStorage].
 */
object MobileCoreFactory {

    /**
     * Creates a Mobile Core instance without device signing support.
     * Retained for native apps until their DeviceKeyProvider is available (T-117).
     * Authentication and bookings work normally; no device identity is prepared.
     *
     * @param secureStorage Platform-specific secure storage
     * implementation provided by the native application.
     * @param httpClientEngine Optional platform-specific [HttpClientEngine]
     * (e.g. OkHttp on Android, Darwin on iOS) or mock engine for tests.
     * @return A configured [MobileCoreApi] instance.
     */
    fun create(
        secureStorage: SecureStorage,
        httpClientEngine: HttpClientEngine? = null
    ): MobileCoreApi = createCore(secureStorage, httpClientEngine) { null }

    /**
     * Creates a Mobile Core with shared device registration and signing support.
     * [deviceKeyProvider] owns non-exportable native keys; [secureStorage] stores only
     * user-scoped identity metadata and authentication credentials.
     * [deviceName] is the platform's device model/name, used for backend registration.
     * The core prepares the identity as part of login and session restoration.
     */
    fun create(
        secureStorage: SecureStorage,
        deviceKeyProvider: DeviceKeyProvider,
        deviceName: String,
        httpClientEngine: HttpClientEngine? = null
    ): MobileCoreApi = createCore(secureStorage, httpClientEngine) { backend ->
        val keyManager = DeviceKeyManager(deviceKeyProvider, DeviceIdentityStorage(secureStorage))
        DeviceService(backend, keyManager, deviceName)
    }

    private fun createCore(
        secureStorage: SecureStorage,
        httpClientEngine: HttpClientEngine?,
        createDeviceService: (BackendApiClient) -> DeviceService?
    ): MobileCoreApi {
        val tokenManager = TokenManager(secureStorage)
        val httpClient: HttpClient = HttpClientFactory.create(
            tokenStorage = tokenManager,
            engine = httpClientEngine,
            baseUrl = ApiConfig.BASE_URL
        )
        val backendApiClient = BackendApiClient(httpClient)

        return ServiceFacade(
            tokenStorage = tokenManager,
            apiClient = backendApiClient,
            deviceService = createDeviceService(backendApiClient)
        )
    }
}
