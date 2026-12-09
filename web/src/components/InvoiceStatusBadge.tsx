import { Badge } from '@/components/ui/badge'
import type { Invoice, InvoiceStatus } from '@/services/types'
import { INVOICE_STATUS, isOverdue } from '@/utils/invoice'

const STATUS_VARIANT: Record<InvoiceStatus, 'warning' | 'info' | 'success'> = {
  DUE: 'warning',
  PENDING: 'info',
  PAID: 'success',
}

export function InvoiceStatusBadge({ invoice }: { invoice: Pick<Invoice, 'status' | 'dueDate'> }) {
  if (isOverdue(invoice)) return <Badge variant="danger">Overdue</Badge>
  return <Badge variant={STATUS_VARIANT[invoice.status]}>{INVOICE_STATUS[invoice.status]}</Badge>
}
