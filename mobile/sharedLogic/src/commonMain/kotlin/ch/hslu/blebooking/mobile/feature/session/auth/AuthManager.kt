package ch.hslu.blebooking.mobile.feature.session.auth

import ch.hslu.blebooking.mobile.communication.networking.ApiClient
import ch.hslu.blebooking.mobile.communication.networking.ApiResult
import ch.hslu.blebooking.mobile.communication.networking.dto.request.LoginRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.LogoutRequestDto
import ch.hslu.blebooking.mobile.communication.networking.dto.request.PasswordResetRequestDto
import ch.hslu.blebooking.mobile.feature.session.token.TokenStorage
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import io.ktor.http.HttpStatusCode

/** Coordinates authentication, token storage, and access token renewal. */
internal class AuthManager(
    private val tokenStorage: TokenStorage,
    private val apiClient: ApiClient
) {

    suspend fun login(
        identifier: String,
        password: String
    ) {
        if (!identifier.isValidEmail()) {
            throw MobileCoreException(MobileCoreErrorCode.VALIDATION_ERROR, "Invalid email")
        }
        val request = LoginRequestDto(
            identifier = identifier,
            password = password
        )

        when (val result = apiClient.login(request)) {

            is ApiResult.Success -> {
                val loginResponse = result.data

                tokenStorage.storeTokens(
                    loginResponse.accessToken,
                    loginResponse.refreshToken
                )
                apiClient.clearAuthCache()
            }

            is ApiResult.Error -> {
                throw result.toMobileCoreException()
            }
        }

    }

    suspend fun requestPasswordReset(email: String) {
        val address = email.trim()
        if (address.length > 255 || !address.isValidEmail()) {
            throw MobileCoreException(MobileCoreErrorCode.VALIDATION_ERROR, "Invalid email")
        }

        // Keep account-specific response details out of the public exception.
        val code = when (val result = apiClient.requestPasswordReset(PasswordResetRequestDto(address))) {
            is ApiResult.Success -> return
            is ApiResult.NetworkError, is ApiResult.Timeout -> MobileCoreErrorCode.NETWORK_ERROR
            is ApiResult.HttpError -> when (result.status) {
                HttpStatusCode.BadRequest -> MobileCoreErrorCode.VALIDATION_ERROR
                HttpStatusCode.TooManyRequests -> MobileCoreErrorCode.TOO_MANY_REQUESTS
                else -> MobileCoreErrorCode.SERVER_ERROR
            }
            else -> MobileCoreErrorCode.UNKNOWN_ERROR
        }
        throw MobileCoreException(code, code.message)
    }

    suspend fun logout() {
        val rt = tokenStorage.getRefreshToken()
        if (rt.isNullOrBlank()) {
            clearTokens()
            return
        }
        val request = LogoutRequestDto(
            refreshToken = rt
        )
        when (val result = apiClient.logout(request)) {
            is ApiResult.Success -> {
                clearTokens()
            }
            is ApiResult.Error -> {
                throw result.toMobileCoreException()
            }
        }
    }

    internal fun clearTokens() {
        try {
            tokenStorage.clearTokens()
        } finally {
            apiClient.clearAuthCache()
        }
    }

    private fun ApiResult.Error.toMobileCoreException(): MobileCoreException {
        val code = when (this) {
            is ApiResult.HttpError -> if (status.value == 503) {
                MobileCoreErrorCode.SERVER_ERROR
            } else {
                MobileCoreErrorCode.fromHttpStatus(status.value)
            }
            is ApiResult.NetworkError, is ApiResult.Timeout -> MobileCoreErrorCode.NETWORK_ERROR
            is ApiResult.DecodingError, is ApiResult.UnexpectedError -> MobileCoreErrorCode.UNKNOWN_ERROR
        }
        return MobileCoreException(
            code = code,
            message = message.takeIf { it.isNotBlank() } ?: code.message,
            cause = cause,
        )
    }

    private fun String.isValidEmail(): Boolean {
        if (isBlank()) return false
        val emailRegex = Regex(
            """^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$"""
        )

        return emailRegex.matches(this)
    }
}
