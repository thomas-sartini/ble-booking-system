package ch.hslu.blebooking.mobile.ui.screens.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.hslu.blebooking.mobile.R
import ch.hslu.blebooking.mobile.api.main.MobileCoreApi
import ch.hslu.blebooking.mobile.feature.terminal.model.PendingOperationInfo
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile
import ch.hslu.blebooking.mobile.ui.helpers.coreErrorMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val userProfile: UserProfile? = null,
    val pendingOperation: PendingOperationInfo? = null,
    val profileLoading: Boolean = false,
    val pendingLoading: Boolean = false,
    val loggingOut: Boolean = false,
    val loggedOut: Boolean = false,
    @StringRes val profileError: Int? = null,
    @StringRes val pendingError: Int? = null,
    @StringRes val logoutError: Int? = null
)

@HiltViewModel
class HomeViewModel @Inject constructor(private val core: MobileCoreApi) : ViewModel() {
    private val mutableState = MutableStateFlow(HomeUiState())
    val state = mutableState.asStateFlow()
    private var profileJob: Job? = null
    private var pendingJob: Job? = null

    init {
        loadUserProfile()
        loadPendingOperation()
    }

    fun loadUserProfile() {
        if (profileJob?.isActive == true || state.value.loggingOut || state.value.loggedOut) return
        mutableState.update { it.copy(profileLoading = true, profileError = null) }
        profileJob = viewModelScope.launch {
            try {
                val profile = core.getUserProfile()
                mutableState.update { it.copy(userProfile = profile) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(profileError = coreErrorMessage(error, R.string.home_profile_error)) }
            } finally {
                mutableState.update { it.copy(profileLoading = false) }
            }
        }
    }

    fun loadPendingOperation() {
        if (pendingJob?.isActive == true || state.value.loggingOut || state.value.loggedOut) return
        mutableState.update { it.copy(pendingLoading = true, pendingError = null) }
        pendingJob = viewModelScope.launch {
            try {
                val pending = core.getPendingOperationInfo()
                mutableState.update { it.copy(pendingOperation = pending) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(pendingError = coreErrorMessage(error, R.string.home_pending_error)) }
            } finally {
                mutableState.update { it.copy(pendingLoading = false) }
            }
        }
    }

    fun logout() {
        if (state.value.loggingOut || state.value.loggedOut) return
        mutableState.update { it.copy(loggingOut = true, logoutError = null) }
        profileJob?.cancel()
        pendingJob?.cancel()
        viewModelScope.launch {
            try {
                core.logout()
                mutableState.value = HomeUiState(loggedOut = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update { it.copy(logoutError = coreErrorMessage(error, R.string.logout_error)) }
            } finally {
                mutableState.update { it.copy(loggingOut = false) }
            }
        }
    }
}
