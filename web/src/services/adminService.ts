import { apiRequest } from './apiClient'
import type {
  ProvisioningBundle, ReceiptConflict, RegisterTerminalRequest, Terminal, TerminalStatus,
} from './types'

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
}
