package ch.hslu.blebooking.backend.user;

/**
 * Account status as the admin API shows it. {@code DEACTIVATED} is stored as {@link UserStatus#DISABLED}.
 */
public enum AccountStatus {

	ACTIVE,
	DEACTIVATED,
	/** Created without a password; cannot be set through the admin API. */
	INVITED;

	public static AccountStatus of(UserStatus status) {
		return switch (status) {
			case ACTIVE -> ACTIVE;
			case DISABLED -> DEACTIVATED;
			case INVITED -> INVITED;
		};
	}

	public UserStatus toUserStatus() {
		return switch (this) {
			case ACTIVE -> UserStatus.ACTIVE;
			case DEACTIVATED -> UserStatus.DISABLED;
			case INVITED -> UserStatus.INVITED;
		};
	}

}
