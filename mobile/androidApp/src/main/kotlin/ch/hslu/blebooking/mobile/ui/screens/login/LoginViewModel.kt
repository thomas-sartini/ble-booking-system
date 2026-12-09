package ch.hslu.blebooking.mobile.ui.screens.login

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.ui.helpers.coreErrorMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LoginUiState(
    val isLoading: Boolean = false,
    val authenticated: Boolean = false,
    @StringRes val error: Int? = null
)

@HiltViewModel
class LoginViewModel @Inject constructor(private val core: MobileCoreApi) : ViewModel() {
    private val mutableState = MutableStateFlow(LoginUiState())
    val state = mutableState.asStateFlow()

    fun signIn(email: String, password: String) {
        if (state.value.isLoading || state.value.authenticated) return
        if (email.isBlank() || password.isEmpty()) {
            mutableState.value = LoginUiState(error = R.string.login_error_required_fields)
            return
        }
        mutableState.value = LoginUiState(isLoading = true)
        viewModelScope.launch {
            try {
                core.login(email.trim(), password)
                mutableState.value = LoginUiState(authenticated = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.value = LoginUiState(error = coreErrorMessage(error, R.string.login_error_failed))
            } finally {
                mutableState.value = state.value.copy(isLoading = false)
            }
        }
    }
}
