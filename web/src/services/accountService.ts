import { apiRequest } from './apiClient'
import type { AcceptInvitationRequest, InvitationInfo } from './types'
import type { User } from './authService'

/** Public calls behind the links in invitation and password reset mails. The token in the path is the credential. */
export const accountService = {
  /** 410 INVITATION_INVALID for an unknown, expired, revoked or used token. */
  getInvitation(token: string, signal?: AbortSignal) {
    return apiRequest<InvitationInfo>(`/invitations/${encodeURIComponent(token)}`, { signal })
  },
  /** Creates the account with the role of the invitation. Does not sign in. */
  acceptInvitation(token: string, request: AcceptInvitationRequest) {
    return apiRequest<User>(`/invitations/${encodeURIComponent(token)}/accept`, { method: 'POST', body: request })
  },
  /** Always succeeds (202), whether the address is registered or not. */
  requestPasswordReset(email: string) {
    return apiRequest<void>('/auth/password-reset', { method: 'POST', body: { email } })
  },
  /** 410 RESET_TOKEN_INVALID for an unknown, expired or used token. Ends all sessions of the user. */
  resetPassword(token: string, password: string) {
    return apiRequest<void>(`/auth/password-reset/${encodeURIComponent(token)}`, { method: 'POST', body: { password } })
  },
}
