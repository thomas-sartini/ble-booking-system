package ch.hslu.blebooking.mobile.api.main

import ch.hslu.blebooking.mobile.api.ble.BleManager
import ch.hslu.blebooking.mobile.api.crypto.DeviceKeyProvider
import ch.hslu.blebooking.mobile.api.storage.SecureStorage
import ch.hslu.blebooking.mobile.communication.networking.ApiConfig
import ch.hslu.blebooking.mobile.communication.networking.BackendApiClient
import ch.hslu.blebooking.mobile.communication.networking.HttpClientFactory
import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.booking.BookingService
import ch.hslu.blebooking.mobile.feature.device.DeviceManager
import ch.hslu.blebooking.mobile.feature.device.identity.DeviceIdentityStorage
import ch.hslu.blebooking.mobile.feature.device.keys.DeviceKeyManager
import ch.hslu.blebooking.mobile.feature.session.SessionService
import ch.hslu.blebooking.mobile.feature.terminal.TerminalService
import ch.hslu.blebooking.mobile.feature.terminal.access.AccessManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.CourierOutbox
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingManager
import ch.hslu.blebooking.mobile.feature.terminal.pending.PendingProofStore
import ch.hslu.blebooking.mobile.feature.terminal.pending.ReceiptSyncService
import ch.hslu.blebooking.mobile.feature.terminal.pending.TerminalKeyStore
import ch.hslu.blebooking.mobile.feature.terminal.ticket.TicketManager
import ch.hslu.blebooking.mobile.feature.session.token.TokenManager
import ch.hslu.blebooking.mobile.feature.user.UserService
import io.ktor.client.engine.HttpClientEngine
import kotlin.time.Clock

/** Assembles the shared core from the platform's storage, device key and BLE adapters. */
object MobileCoreFactory {
    fun create(
        secureStorage: SecureStorage,
        deviceKeyProvider: DeviceKeyProvider,
        deviceName: String,
        bleManager: BleManager,
        httpClientEngine: HttpClientEngine? = null
    ): MobileCoreApi {
        val tokenManager = TokenManager(secureStorage)
        val client = HttpClientFactory.create(
            tokenStorage = tokenManager,
            engine = httpClientEngine,
            baseUrl = ApiConfig.BASE_URL
        )
        val backend = BackendApiClient(client)
        val keyManager = DeviceKeyManager(deviceKeyProvider, DeviceIdentityStorage(secureStorage))
        val users = UserService(backend)
        val session = SessionService(
            tokenManager, AuthManager(tokenManager, backend), users,
            DeviceManager(backend, keyManager, deviceName)
        )
        val keys = TerminalKeyStore(secureStorage)
        val store = PendingProofStore(secureStorage)
        val pending = PendingManager(store, keys)
        val sync = ReceiptSyncService(backend, store, keys, CourierOutbox(secureStorage))
        val tickets = TicketManager(backend, Clock.System, keys)
        val access = AccessManager(session, bleManager, pending, sync, tickets, Clock.System)
        return ServiceFacade(
            session, BookingService(backend), users,
            TerminalService(session, tickets, pending, sync, access)
        )
    }

    /** Keeps the current Swift call compiling until iOS supplies device keys and BLE. */
    @Suppress("UNUSED_PARAMETER")
    fun create(
        secureStorage: SecureStorage,
        httpClientEngine: HttpClientEngine? = null
    ): MobileCoreApi = throw NotImplementedError("iOS core integration is not implemented")
}
