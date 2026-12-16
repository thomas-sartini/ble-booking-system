package ch.hslu.blebooking.mobile.ui.screens.forgotpassword

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.model.error.MobileCoreErrorCode
import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ForgotPasswordUiState {
    data object Idle : ForgotPasswordUiState
    data object Sending : ForgotPasswordUiState
    data object Sent : ForgotPasswordUiState
    data class Failed(@StringRes val message: Int) : ForgotPasswordUiState
}

@HiltViewModel
class ForgotPasswordViewModel @Inject constructor(private val core: MobileCoreApi) : ViewModel() {
    private val mutableState = MutableStateFlow<ForgotPasswordUiState>(ForgotPasswordUiState.Idle)
    val state = mutableState.asStateFlow()

    fun requestReset(email: String) {
        if (state.value == ForgotPasswordUiState.Sending || state.value == ForgotPasswordUiState.Sent) return
        if (email.isBlank()) return

        mutableState.value = ForgotPasswordUiState.Sending
        viewModelScope.launch {
            mutableState.value = try {
                core.requestPasswordReset(email.trim())
                ForgotPasswordUiState.Sent
            } catch (error: CancellationException) {
                mutableState.value = ForgotPasswordUiState.Idle
                throw error
            } catch (error: MobileCoreException) {
                val message = when (error.code) {
                    MobileCoreErrorCode.VALIDATION_ERROR -> R.string.forgot_password_invalid_email
                    MobileCoreErrorCode.NETWORK_ERROR -> R.string.ticket_network
                    MobileCoreErrorCode.TOO_MANY_REQUESTS -> R.string.forgot_password_rate_limit
                    else -> R.string.forgot_password_error
                }
                ForgotPasswordUiState.Failed(message)
            } catch (_: Exception) {
                ForgotPasswordUiState.Failed(R.string.forgot_password_error)
            }
        }
    }
}
