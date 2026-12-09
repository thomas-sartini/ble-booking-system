package ch.hslu.blebooking.mobile.feature.user.model

/**
 * Shared Mobile user-profile model containing user personal information.
 */
data class UserProfile(
    val firstName: String,
    val lastName: String,
    val username: String,
    val email: String,
    val role: Role,
    val id: Long? = null
)
