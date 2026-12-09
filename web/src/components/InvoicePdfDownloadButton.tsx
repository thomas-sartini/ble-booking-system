import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { invoiceService } from '@/services/invoiceService'
import type { Invoice } from '@/services/types'
import { messageForError } from '@/services/errorMessages'

export function InvoicePdfDownloadButton({ invoice }: { invoice: Pick<Invoice, 'id' | 'invoiceNumber'> }) {
  const [busy, setBusy] = useState(false)

  const download = async () => {
    setBusy(true)
    try {
      const blob = await invoiceService.downloadPdf(invoice.id)
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = `${invoice.invoiceNumber}.pdf`
      document.body.appendChild(link)
      link.click()
      link.remove()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (error) {
      toast.error(messageForError(error))
    } finally {
      setBusy(false)
    }
  }

  return <Button onClick={() => void download()} disabled={busy}>{busy ? 'Downloading…' : 'Download PDF'}</Button>
}
