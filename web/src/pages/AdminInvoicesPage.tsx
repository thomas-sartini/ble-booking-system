import { useState, type FormEvent } from 'react'
import { toast } from 'sonner'
import { ADMIN_ONLY_MESSAGE } from '@/components/AdminRoute'
import { FilterField, Pagination } from '@/components/AdminList'
import { ConfirmDialog } from '@/components/ConfirmDialog'
import { InvoicePdfDownloadButton } from '@/components/InvoicePdfDownloadButton'
import { InvoiceStatusBadge } from '@/components/InvoiceStatusBadge'
import { PageHeader } from '@/components/PageHeader'
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useLoad } from '@/hooks/useLoad'
import { invoiceService } from '@/services/invoiceService'
import type { AdminInvoiceFilter, Invoice, InvoiceStatus } from '@/services/types'
import { messageForError } from '@/services/errorMessages'
import { invoiceAmount, invoiceDate, INVOICE_STATUS } from '@/utils/invoice'
import { selectClass } from '@/utils/adminFilters'

interface Draft {
  status: '' | InvoiceStatus
  userId: string
}

const EMPTY: Draft = { status: '', userId: '' }
const STATUSES: InvoiceStatus[] = ['DUE', 'PENDING', 'PAID']

export function AdminInvoicesPage() {
  const [draft, setDraft] = useState<Draft>(EMPTY)
  const [filter, setFilter] = useState<AdminInvoiceFilter>({})
  const [page, setPage] = useState(0)
  const [formError, setFormError] = useState<string | null>(null)
  const [pending, setPending] = useState<{ invoice: Invoice; status: InvoiceStatus } | null>(null)
  const [busy, setBusy] = useState(false)
  const [changeError, setChangeError] = useState<string | null>(null)
  const { state, reload } = useLoad(
    (signal) => invoiceService.listAdmin(filter, page, signal),
    JSON.stringify({ filter, page }),
  )

  const apply = (event: FormEvent) => {
    event.preventDefault()
    const userId = draft.userId.trim()
    if (userId && !/^\d+$/.test(userId)) {
      setFormError('User ID must be a number.')
      return
    }
    setFormError(null)
    setFilter({ status: draft.status || undefined, userId: userId ? Number(userId) : undefined })
    setPage(0)
  }

  const reset = () => {
    setDraft(EMPTY)
    setFilter({})
    setFormError(null)
    setPage(0)
  }

  const confirmStatus = async () => {
    if (!pending) return
    setBusy(true)
    setChangeError(null)
    try {
      await invoiceService.changeStatus(pending.invoice.id, pending.status)
      toast.success(`Invoice ${pending.invoice.invoiceNumber} status updated.`)
      setPending(null)
      reload()
    } catch (error) {
      const message = messageForError(error)
      setChangeError(message)
      toast.error(message)
    } finally {
      setBusy(false)
    }
  }

  const filtered = Object.values(filter).some((value) => value !== undefined)

  return (
    <>
      <PageHeader title="Invoices" subtitle="Manage invoices and update their payment status." />
      <form onSubmit={apply} aria-label="Filter invoices" className="mb-5 rounded-xl border bg-card p-4 shadow-xs">
        <div className="grid gap-4 sm:grid-cols-2">
          <FilterField id="invoice-status-filter" label="Status">
            <select id="invoice-status-filter" className={selectClass} value={draft.status}
              onChange={(event) => setDraft((current) => ({ ...current, status: event.target.value as Draft['status'] }))}>
              <option value="">All statuses</option>
              {STATUSES.map((status) => <option key={status} value={status}>{INVOICE_STATUS[status]}</option>)}
            </select>
          </FilterField>
          <FilterField id="invoice-user-filter" label="User ID">
            <Input id="invoice-user-filter" inputMode="numeric" value={draft.userId}
              onChange={(event) => setDraft((current) => ({ ...current, userId: event.target.value }))} />
          </FilterField>
        </div>
        {formError && <p role="alert" className="mt-3 text-sm text-destructive">{formError}</p>}
        <div className="mt-4 flex gap-2">
          <Button type="submit">Apply filters</Button>
          <Button type="button" variant="ghost" onClick={reset}>Reset filters</Button>
        </div>
      </form>

      {state.status === 'loading' && <LoadingView label="Loading invoices…" rows={3} />}
      {state.status === 'error' && <ErrorView message={state.code === 'FORBIDDEN' ? ADMIN_ONLY_MESSAGE : state.message} code={state.code} onRetry={reload} />}
      {state.status === 'ready' && state.data.items.length === 0 && (
        <EmptyView message="No invoices found." text={filtered ? 'No invoices match these filters.' : 'Invoices will appear here.'}
          action={filtered ? { label: 'Reset filters', onClick: reset } : undefined} />
      )}
      {state.status === 'ready' && state.data.items.length > 0 && (
        <>
          <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
            <Table>
              <TableHeader className="bg-muted/60">
                <TableRow>
                  <TableHead className="px-4">Invoice number</TableHead>
                  <TableHead>User</TableHead>
                  <TableHead>Resource</TableHead>
                  <TableHead>Date</TableHead>
                  <TableHead>Due date</TableHead>
                  <TableHead className="text-right">Amount CHF</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead>PDF</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {state.data.items.map((invoice) => (
                  <TableRow key={invoice.id} className="h-14">
                    <TableCell className="px-4 font-medium">{invoice.invoiceNumber}</TableCell>
                    <TableCell>
                      <span>{invoice.userName ?? `User #${invoice.userId}`}</span>
                      {invoice.userEmail && <span className="block text-xs text-muted-foreground">{invoice.userEmail}</span>}
                    </TableCell>
                    <TableCell>{invoice.resourceName}</TableCell>
                    <TableCell>{invoiceDate(invoice.createdAt)}</TableCell>
                    <TableCell>{invoiceDate(invoice.dueDate)}</TableCell>
                    <TableCell className="text-right tabular-nums">{invoiceAmount(invoice.finalPrice)}</TableCell>
                    <TableCell>
                      <div className="flex min-w-40 flex-col gap-2">
                        <InvoiceStatusBadge invoice={invoice} />
                        <select aria-label={`Status for invoice ${invoice.invoiceNumber}`} className={selectClass}
                          value={pending?.invoice.id === invoice.id ? pending.status : invoice.status}
                          onChange={(event) => {
                            const next = event.target.value as InvoiceStatus
                            if (next !== invoice.status) {
                              setChangeError(null)
                              setPending({ invoice, status: next })
                            }
                          }}>
                          {STATUSES.map((status) => <option key={status} value={status}>{INVOICE_STATUS[status]}</option>)}
                        </select>
                      </div>
                    </TableCell>
                    <TableCell><InvoicePdfDownloadButton invoice={invoice} /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
          <Pagination page={page} size={state.data.size} total={state.data.total} noun={['invoice', 'invoices']} onPage={setPage} />
        </>
      )}
      {pending && (
        <ConfirmDialog title="Change invoice status?"
          description={`${pending.invoice.invoiceNumber} will be set to “${INVOICE_STATUS[pending.status]}”.`}
          confirmLabel="Change status" busy={busy} error={changeError}
          onDismiss={() => { if (!busy) { setPending(null); setChangeError(null) } }} onConfirm={() => void confirmStatus()}>
          <p className="text-sm">The status will be saved and the user will be notified.</p>
        </ConfirmDialog>
      )}
    </>
  )
}
