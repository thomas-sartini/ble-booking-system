package ch.hslu.blebooking.mobile.application

import ch.hslu.blebooking.mobile.model.DeviceIdentity
import ch.hslu.blebooking.mobile.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.model.UserProfile
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.token.TokenStorage
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coordinates authentication and device identity preparation for the authenticated account. */
internal class SessionService(
    private val storage: TokenStorage,
    private val auth: AuthService,
    private val users: UserService,
    private val devices: DeviceService? = null,
) {
    // Account changes must not replace the credentials used by an in-flight registration.
    private val mutex = Mutex()

    /** Serializes an access attempt with login/logout/restore so it cannot cross account identities. */
    suspend fun <T> withRegisteredDevice(action: suspend (DeviceIdentity) -> T): T = mutex.withLock {
        if (storage.getAccessToken().isNullOrBlank()) {
            throw MobileCoreException(MobileCoreErrorCode.UNAUTHORIZED, "Restore the authenticated session first")
        }
        val service = devices
            ?: throw MobileCoreException(MobileCoreErrorCode.DEVICE_KEY_ERROR, "Device signing support is required")
        val userId = users.getUserProfile().id?.takeIf { it > 0 }
            ?: throw MobileCoreException(MobileCoreErrorCode.UNKNOWN_ERROR, "Missing authenticated user ID")
        action(service.requireRegisteredIdentity(userId))
    }

    suspend fun login(identifier: String, password: String) = mutex.withLock {
        auth.login(identifier, password)
        if (devices != null) {
            prepareDeviceIdentity(users.getUserProfile())
        }
    }

    suspend fun logout() = mutex.withLock {
        // AuthService removes only tokens; user-bound keys and metadata survive logout.
        auth.logout()
    }

    suspend fun restoreSession(): SessionRestoreResult = mutex.withLock {
        try {
            if (storage.getRefreshToken().isNullOrBlank()) {
                auth.clearTokens()
                SessionRestoreResult.Unauthenticated
            } else {
                val profile = users.getUserProfile()
                prepareDeviceIdentity(profile)
                SessionRestoreResult.Authenticated(profile)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MobileCoreException) {
            if (e.code == MobileCoreErrorCode.UNAUTHORIZED) {
                try {
                    auth.clearTokens()
                    SessionRestoreResult.Unauthenticated
                } catch (cleanup: MobileCoreException) {
                    SessionRestoreResult.Failed(cleanup)
                }
            } else {
                SessionRestoreResult.Failed(e)
            }
        }
    }

    private suspend fun prepareDeviceIdentity(profile: UserProfile) {
        val service = devices ?: return
        val userId = profile.id?.takeIf { it > 0 }
            ?: throw MobileCoreException(MobileCoreErrorCode.UNKNOWN_ERROR, "Missing authenticated user ID")
        service.ensureDeviceIdentity(userId)
    }
}
