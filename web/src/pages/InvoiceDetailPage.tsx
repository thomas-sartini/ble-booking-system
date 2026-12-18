import { ArrowLeft } from 'lucide-react'
import { Link, useParams } from 'react-router-dom'
import { InvoicePdfDownloadButton } from '@/components/InvoicePdfDownloadButton'
import { InvoiceStatusBadge } from '@/components/InvoiceStatusBadge'
import { PageHeader } from '@/components/PageHeader'
import { ErrorView, LoadingView } from '@/components/StateViews'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { useLoad } from '@/hooks/useLoad'
import { invoiceService } from '@/services/invoiceService'
import type { BookingEndReason } from '@/services/types'
import { END_REASON_LABEL } from '@/utils/booking'
import { invoiceAmount, invoiceDate, invoiceDateTime } from '@/utils/invoice'

function BackLink() {
  return (
    <Link to="/invoices" className="mb-1 inline-flex items-center gap-1 rounded-sm text-sm font-medium text-muted-foreground hover:text-foreground">
      <ArrowLeft className="size-4" aria-hidden="true" /> Invoices
    </Link>
  )
}

export function InvoiceDetailPage() {
  const { id = '' } = useParams()
  const { state, reload } = useLoad((signal) => invoiceService.get(id, signal), id)

  if (state.status === 'loading') return <LoadingView label="Loading invoice…" rows={2} />
  if (state.status === 'error') return <><BackLink /><ErrorView message={state.message} code={state.code} onRetry={reload} /></>

  const invoice = state.data
  return (
    <>
      <PageHeader
        title={invoice.invoiceNumber}
        back={<BackLink />}
        subtitle={invoice.resourceName}
        meta={<div className="mt-2"><InvoiceStatusBadge invoice={invoice} /></div>}
        action={<InvoicePdfDownloadButton invoice={invoice} />}
      />
      <Card className="mb-5">
        <CardHeader><CardTitle>Invoice details</CardTitle></CardHeader>
        <CardContent>
          <dl className="grid gap-x-6 gap-y-3 text-sm sm:grid-cols-2 lg:grid-cols-3">
            <div><dt className="text-muted-foreground">Invoice date</dt><dd>{invoiceDate(invoice.createdAt)}</dd></div>
            <div><dt className="text-muted-foreground">Due date</dt><dd>{invoiceDate(invoice.dueDate)}</dd></div>
            <div><dt className="text-muted-foreground">Booking</dt><dd><Link className="underline-offset-4 hover:underline" to={`/bookings/${invoice.bookingId}`}>Booking #{invoice.bookingId}</Link></dd></div>
            <div><dt className="text-muted-foreground">Booked</dt><dd>{invoiceDateTime(invoice.bookedStart)} – {invoiceDateTime(invoice.bookedEnd)}</dd></div>
            <div><dt className="text-muted-foreground">Actual</dt><dd>{invoice.actualStart ? invoiceDateTime(invoice.actualStart) : 'No check-in'}{invoice.actualEnd ? ` – ${invoiceDateTime(invoice.actualEnd)}` : ''}</dd></div>
            {invoice.endReason && <div><dt className="text-muted-foreground">End reason</dt><dd>{END_REASON_LABEL[invoice.endReason as BookingEndReason] ?? invoice.endReason}</dd></div>}
          </dl>
        </CardContent>
      </Card>
      <div className="overflow-x-auto rounded-xl border bg-card shadow-xs">
        <Table>
          <TableHeader className="bg-muted/60">
            <TableRow>
              <TableHead className="px-4">Description</TableHead>
              <TableHead>Quantity</TableHead>
              <TableHead>Rate</TableHead>
              <TableHead className="px-4 text-right">Amount CHF</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {invoice.positions.map((position, index) => (
              <TableRow key={`${position.kind}-${index}`} className="h-12">
                <TableCell className="px-4">{position.label}</TableCell>
                <TableCell>{position.quantityMinutes === null ? '' : `${position.quantityMinutes} min`}</TableCell>
                <TableCell>{position.rate === null ? '' : `CHF ${invoiceAmount(position.rate)} / h`}</TableCell>
                <TableCell className="px-4 text-right tabular-nums">{invoiceAmount(position.amount)}</TableCell>
              </TableRow>
            ))}
            <TableRow className="h-14 font-semibold">
              <TableCell colSpan={3} className="px-4 text-right">Total CHF</TableCell>
              <TableCell className="px-4 text-right tabular-nums">{invoiceAmount(invoice.finalPrice)}</TableCell>
            </TableRow>
          </TableBody>
        </Table>
      </div>
    </>
  )
}
