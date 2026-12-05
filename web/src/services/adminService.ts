import { apiRequest } from './apiClient'
import type {
  AdminBooking, AdminBookingFilter, AuditLogEntry, AuditLogFilter, Page, ProvisioningBundle, ReceiptConflict,
  RegisterTerminalRequest, Terminal, TerminalStatus,
} from './types'

/** Page size of the admin lists; the backend allows at most 100. */
export const ADMIN_PAGE_SIZE = 20

// ble-protocol.md §12.4. ADMIN only; other roles get 403 FORBIDDEN.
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
}
