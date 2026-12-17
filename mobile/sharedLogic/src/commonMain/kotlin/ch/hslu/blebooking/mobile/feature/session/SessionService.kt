package ch.hslu.blebooking.mobile.feature.session

import ch.hslu.blebooking.mobile.feature.session.auth.AuthManager
import ch.hslu.blebooking.mobile.feature.device.DeviceManager
import ch.hslu.blebooking.mobile.feature.user.UserService

import ch.hslu.blebooking.mobile.feature.device.model.DeviceIdentity
import ch.hslu.blebooking.mobile.feature.session.model.SessionRestoreResult
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.feature.session.token.TokenStorage
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Coordinates authentication and device identity preparation for the authenticated account. */
internal class SessionService(
    private val storage: TokenStorage,
    private val auth: AuthManager,
    private val users: UserService,
    private val devices: DeviceManager,
) {
    // Account changes must not replace the credentials used by an in-flight registration.
    private val mutex = Mutex()

    /** Serializes an access attempt with login/logout/restore so it cannot cross account identities. */
    suspend fun <T> withRegisteredDevice(action: suspend (DeviceIdentity) -> T): T = mutex.withLock {
        if (storage.getAccessToken().isNullOrBlank()) {
            throw MobileCoreException(MobileCoreErrorCode.UNAUTHORIZED, "Restore the authenticated session first")
        }
        val userId = users.getUserProfile().id?.takeIf { it > 0 }
            ?: throw MobileCoreException(MobileCoreErrorCode.UNKNOWN_ERROR, "Missing authenticated user ID")
        action(devices.requireRegisteredIdentity(userId))
    }

    /** Called only inside withRegisteredDevice, which keeps the account identity stable. */
    suspend fun signDeviceProof(identity: DeviceIdentity, data: ByteArray): ByteArray =
        devices.sign(identity.userId, data)

    suspend fun login(identifier: String, password: String) = mutex.withLock {
        auth.login(identifier, password)
        prepareDeviceIdentity(users.getUserProfile())
    }

    suspend fun requestPasswordReset(email: String) = auth.requestPasswordReset(email)

    suspend fun logout() = mutex.withLock {
        // AuthManager removes only tokens; user-bound keys and metadata survive logout.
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
        val userId = profile.id?.takeIf { it > 0 }
            ?: throw MobileCoreException(MobileCoreErrorCode.UNKNOWN_ERROR, "Missing authenticated user ID")
        devices.ensureDeviceIdentity(userId)
    }
}
