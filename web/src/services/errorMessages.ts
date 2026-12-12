import { ApiError } from './apiClient'

export const GENERIC_ERROR_MESSAGE = 'Something went wrong. Please try again.'

/**
 * User-facing text per error code (booking-api.md §7, ble-protocol.md §12). Never branches on `detail` text.
 * `overrides` lets a page word a code for its own context (e.g. NOT_FOUND for a terminal).
 */
export function messageForError(err: unknown, overrides: Partial<Record<string, string>> = {}): string {
  if (!(err instanceof ApiError)) return GENERIC_ERROR_MESSAGE
  const override = overrides[err.code]
  if (override) return override
  switch (err.code) {
    case 'BOOKING_OVERLAP':
      return 'Someone just booked this time. Please choose another slot.'
    case 'OUTSIDE_AVAILABILITY':
      return 'This time is not bookable for you.'
    case 'INVALID_STATUS':
      return 'This booking can no longer be cancelled.'
    case 'CHANGE_WINDOW_CLOSED':
      return 'The check-in window has opened, the booking can no longer be changed.'
    case 'NOT_FOUND':
      return 'This resource or booking is not available.'
    case 'FORBIDDEN':
      return 'Your account is not active. Please contact an administrator.'
    case 'VALIDATION_ERROR':
      return err.detail ?? GENERIC_ERROR_MESSAGE
    // ble-protocol.md §12.5
    case 'DEVICE_EXISTS':
      return 'This device key is already registered to another account.'
    case 'DEVICE_REVOKED':
      return 'This device has been blocked. Register it again in the app.'
    case 'BOOKING_NOT_ACTIVE':
      return 'This booking is not active.'
    case 'OUTSIDE_CHECKIN_WINDOW':
      return 'Check-in is only possible from 10 minutes before the start until 10 minutes before the end.'
    case 'NO_TERMINAL':
      return 'This resource has no active terminal.'
    case 'TERMINAL_EXISTS':
      return 'This resource already has a terminal. Remove the old terminal first.'
    // accounts, invitations, password reset
    case 'USER_EXISTS':
      return err.detail ?? 'This email address or username is already registered.'
    case 'SELF_CHANGE_FORBIDDEN':
      return 'You cannot deactivate or demote your own account.'
    case 'LAST_ADMIN':
      return 'The last active administrator cannot be deactivated or demoted.'
    case 'INVITATION_INVALID':
      return 'This invitation link is invalid, expired or has already been used. Ask an administrator for a new one.'
    case 'RESET_TOKEN_INVALID':
      return 'This link is invalid, expired or has already been used. Request a new one.'
    case 'TOO_MANY_REQUESTS':
      return 'Too many requests. Please wait a moment and try again.'
    default:
      return GENERIC_ERROR_MESSAGE
  }
}

/** The API error code, if the error came from the API client. Views use it only to pick title and icon. */
export function codeOf(err: unknown): string | undefined {
  return err instanceof ApiError ? err.code : undefined
}
