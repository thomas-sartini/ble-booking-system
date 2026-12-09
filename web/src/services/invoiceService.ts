import { apiBlobRequest, apiRequest } from './apiClient'
import { ADMIN_PAGE_SIZE } from './adminService'
import type { AdminInvoiceFilter, Invoice, InvoiceStatus, Page } from './types'

export const invoiceService = {
  listMine(signal?: AbortSignal) {
    return apiRequest<Invoice[]>('/invoices', { signal })
  },
  get(id: number | string, signal?: AbortSignal) {
    return apiRequest<Invoice>(`/invoices/${id}`, { signal })
  },
  downloadPdf(id: number | string) {
    return apiBlobRequest(`/invoices/${id}/pdf`)
  },
  listAdmin(filter: AdminInvoiceFilter, page: number, signal?: AbortSignal) {
    return apiRequest<Page<Invoice>>('/admin/invoices', {
      query: { ...filter, page, size: ADMIN_PAGE_SIZE }, signal,
    })
  },
  changeStatus(id: number, status: InvoiceStatus) {
    return apiRequest<Invoice>(`/admin/invoices/${id}`, { method: 'PATCH', body: { status } })
  },
}
