import { apiRequest } from './apiClient'
import type {
  AdminBooking, AdminBookingFilter, AdminResourceDetails, AdminResourceFilter, AdminResourceSummary, AuditLogEntry,
  AuditLogFilter, Page, ProvisioningBundle, ReceiptConflict, RegisterTerminalRequest, ResourceRequest,
  ResourceStatus, ResourceStatusResult, Terminal, TerminalStatus,
  AdminUser, AdminUserFilter, BulkInvitationResult, Invitation, Role, UpdateUserRequest,
} from './types'

/** Page size of the admin lists; the backend allows at most 100. */
export const ADMIN_PAGE_SIZE = 20

/** Rows per bulk invitation; the backend rejects more. */
export const MAX_BULK_INVITATIONS = 200

// ble-protocol.md §12.4. ADMIN only; other roles get 403 FORBIDDEN.
// docs/specs/api/rest-api.md. ADMIN only; other roles get 403 FORBIDDEN.
export const adminService = {
  listTerminals(signal?: AbortSignal) {
    return apiRequest<Terminal[]>('/admin/terminals', { signal })
  },
  registerTerminal(request: RegisterTerminalRequest) {
    return apiRequest<ProvisioningBundle>('/admin/terminals', { method: 'POST', body: request })
  },
  /** REMOVED is final; the backend answers 400 VALIDATION_ERROR for any change after it. */
  updateTerminalStatus(id: number, status: TerminalStatus) {
    return apiRequest<Terminal>(`/admin/terminals/${id}`, { method: 'PATCH', body: { status } })
  },
  listOpenReceiptConflicts(signal?: AbortSignal) {
    return apiRequest<ReceiptConflict[]>('/admin/receipt-conflicts', { query: { status: 'OPEN' }, signal })
  },
  /** Idempotent: an already resolved conflict answers 200 as well. Returns the conflict with `resolvedAt`. */
  resolveReceiptConflict(receiptId: string, note: string) {
    return apiRequest<ReceiptConflict>(`/admin/receipt-conflicts/${receiptId}/resolve`, { method: 'POST', body: { note } })
  },
  /** FR-07.04, read-only. Newest first. */
  listAuditLog(filter: AuditLogFilter, page: number, signal?: AbortSignal) {
    return apiRequest<Page<AuditLogEntry>>('/admin/audit-log', {
      query: { ...filter, page, size: ADMIN_PAGE_SIZE }, signal,
    })
  },
  /** FR-04.05: bookings of all users, latest start first. */
  listBookings(filter: AdminBookingFilter, page: number, signal?: AbortSignal) {
    return apiRequest<Page<AdminBooking>>('/admin/bookings', {
      query: { ...filter, page, size: ADMIN_PAGE_SIZE }, signal,
    })
  },
  /** #225: cancels any user's booking (same rules as the owner's cancel). 204, also if already CANCELLED. */
  cancelBooking(id: number | string) {
    return apiRequest<void>(`/admin/bookings/${id}/cancel`, { method: 'POST' })
  },
  /** FR-03.01: all resources including INACTIVE, sorted by name. */
  listResources(filter: AdminResourceFilter, page: number, signal?: AbortSignal) {
    return apiRequest<Page<AdminResourceSummary>>('/admin/resources', {
      query: { status: filter.status, q: filter.q?.trim() || undefined, page, size: ADMIN_PAGE_SIZE }, signal,
    })
  },
  getResource(id: number | string, signal?: AbortSignal) {
    return apiRequest<AdminResourceDetails>(`/admin/resources/${id}`, { signal })
  },
  createResource(request: ResourceRequest) {
    return apiRequest<AdminResourceDetails>('/admin/resources', { method: 'POST', body: request })
  },
  /** Replaces all fields and all windows. Existing bookings keep their price. */
  updateResource(id: number, request: ResourceRequest) {
    return apiRequest<AdminResourceDetails>(`/admin/resources/${id}`, { method: 'PUT', body: request })
  },
  /** FR-03.02: INACTIVE cancels the future BOOKED bookings; the answer says how many. There is no DELETE. */
  setResourceStatus(id: number, status: ResourceStatus) {
    return apiRequest<ResourceStatusResult>(`/admin/resources/${id}/status`, { method: 'PATCH', body: { status } })
  },
  /** FR-01.03: all accounts, sorted by name. `q` searches email, username and names. */
  listUsers(filter: AdminUserFilter, page: number, signal?: AbortSignal) {
    return apiRequest<Page<AdminUser>>('/admin/users', {
      query: { role: filter.role, status: filter.status, q: filter.q?.trim() || undefined, page, size: ADMIN_PAGE_SIZE }, signal,
    })
  },
  /** Deactivating also ends all sessions of the user. 409: SELF_CHANGE_FORBIDDEN, LAST_ADMIN. */
  updateUser(id: number, request: UpdateUserRequest) {
    return apiRequest<AdminUser>(`/admin/users/${id}`, { method: 'PATCH', body: request })
  },
  /** FR-01.01: open invitations, newest first. */
  listInvitations(page: number, signal?: AbortSignal) {
    return apiRequest<Page<Invitation>>('/admin/invitations', { query: { page, size: ADMIN_PAGE_SIZE }, signal })
  },
  /** Sends the mail asynchronously after the commit; 409 USER_EXISTS if the address is registered. An open invitation for it is replaced. */
  createInvitation(email: string, role: Role) {
    return apiRequest<Invitation>('/admin/invitations', { method: 'POST', body: { email, role } })
  },
  /**
   * Invites up to `MAX_BULK_INVITATIONS` addresses at once. Answers 200 also when rows failed: every row
   * has its own status in the answer, the other rows are invited anyway.
   */
  createInvitations(invitations: { email: string; role: Role }[]) {
    return apiRequest<BulkInvitationResult>('/admin/invitations/bulk', { method: 'POST', body: { invitations } })
  },
  revokeInvitation(id: number) {
    return apiRequest<void>(`/admin/invitations/${id}`, { method: 'DELETE' })
  },
}
