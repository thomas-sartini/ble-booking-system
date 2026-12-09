import { Link } from 'react-router-dom'
import { InvoiceStatusBadge } from '@/components/InvoiceStatusBadge'
import { PageHeader } from '@/components/PageHeader'
import { EmptyView, ErrorView, LoadingView } from '@/components/StateViews'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useLoad } from '@/hooks/useLoad'
import { invoiceService } from '@/services/invoiceService'
import { invoiceAmount, invoiceDate } from '@/utils/invoice'

export function InvoicesPage() {
  const { state, reload } = useLoad((signal) => invoiceService.listMine(signal), 'invoices')

  return (
    <>
      <PageHeader title="Invoices" subtitle="Your invoices and payment status." />
      {state.status === 'loading' && <LoadingView label="Loading invoices…" rows={3} />}
      {state.status === 'error' && <ErrorView message={state.message} code={state.code} onRetry={reload} />}
      {state.status === 'ready' && state.data.length === 0 && <EmptyView message="No invoices yet." />}
      {state.status === 'ready' && state.data.length > 0 && (
        <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
          <Table>
            <TableHeader className="bg-muted/60">
              <TableRow>
                <TableHead className="px-4">Invoice number</TableHead>
                <TableHead>Resource</TableHead>
                <TableHead>Date</TableHead>
                <TableHead>Due date</TableHead>
                <TableHead className="text-right">Amount CHF</TableHead>
                <TableHead>Status</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {state.data.map((invoice) => (
                <TableRow key={invoice.id} className="h-14">
                  <TableCell className="px-4 font-medium">
                    <Link className="underline-offset-4 hover:underline" to={`/invoices/${invoice.id}`}>{invoice.invoiceNumber}</Link>
                  </TableCell>
                  <TableCell>{invoice.resourceName}</TableCell>
                  <TableCell>{invoiceDate(invoice.createdAt)}</TableCell>
                  <TableCell>{invoiceDate(invoice.dueDate)}</TableCell>
                  <TableCell className="text-right tabular-nums">{invoiceAmount(invoice.finalPrice)}</TableCell>
                  <TableCell><InvoiceStatusBadge invoice={invoice} /></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </>
  )
}
