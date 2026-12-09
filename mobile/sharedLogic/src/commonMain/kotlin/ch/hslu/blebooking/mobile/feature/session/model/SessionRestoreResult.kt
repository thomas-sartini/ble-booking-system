package ch.hslu.blebooking.mobile.feature.session.model

import ch.hslu.blebooking.mobile.model.error.MobileCoreException
import ch.hslu.blebooking.mobile.feature.user.model.UserProfile

sealed interface SessionRestoreResult {
    data class Authenticated(val profile: UserProfile) : SessionRestoreResult
    data object Unauthenticated : SessionRestoreResult
    data class Failed(val error: MobileCoreException) : SessionRestoreResult
}
