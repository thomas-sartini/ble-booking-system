import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { server } from '../mocks/server'
import { API, renderApp, setNow, signIn } from '../test/utils'

beforeEach(() => {
  setNow('2026-11-16T10:00:00+01:00')
  signIn()
})

afterEach(() => vi.useRealTimers())

describe('InvoicesPage', () => {
  it('lists invoices with resource, dates, amount, and an overdue badge', async () => {
    renderApp('/invoices')
    const table = await screen.findByRole('table')
    const row = within(table).getAllByRole('row')[1]
    expect(row).toHaveTextContent('RE-2026-000001')
    expect(row).toHaveTextContent('Cargo Bike 1')
    expect(row).toHaveTextContent('01.11.2026')
    expect(row).toHaveTextContent('15.11.2026')
    expect(row).toHaveTextContent('82.50')
    expect(within(row).getByText('Overdue')).toBeInTheDocument()
    expect(within(row).getByRole('link', { name: 'RE-2026-000001' })).toHaveAttribute('href', '/invoices/1')
  })

  it('shows the empty state when the user has no invoices', async () => {
    server.use(http.get(`${API}/invoices`, () => HttpResponse.json([])))
    renderApp('/invoices')
    expect(await screen.findByText('No invoices yet.')).toBeInTheDocument()
  })

  it('shows invoice details and links back to the booking', async () => {
    renderApp('/invoices/1')
    expect(await screen.findByRole('heading', { name: 'RE-2026-000001' })).toBeInTheDocument()
    expect(screen.getByText('Nutzung')).toBeInTheDocument()
    expect(screen.getByText('Überzeit (Faktor 1.5)')).toBeInTheDocument()
    expect(screen.getByText('60 min')).toBeInTheDocument()
    expect(screen.getByText('CHF 90.00 / h')).toBeInTheDocument()
    expect(screen.getByText('Total CHF')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Booking #12' })).toHaveAttribute('href', '/bookings/12')
  })

  it('downloads the PDF with the bearer token and uses the invoice number as filename', async () => {
    let authorization: string | null = null
    let accept: string | null = null
    server.use(http.get(`${API}/invoices/:id/pdf`, ({ request }) => {
      authorization = request.headers.get('Authorization')
      accept = request.headers.get('Accept')
      if (!accept?.includes('application/pdf')) {
        return HttpResponse.json({ code: 'NOT_ACCEPTABLE' }, { status: 406 })
      }
      return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } })
    }))
    const originalCreate = URL.createObjectURL
    const originalRevoke = URL.revokeObjectURL
    const timeout = vi.spyOn(window, 'setTimeout')
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: vi.fn(() => 'blob:invoice') })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: vi.fn() })
    let downloadedFilename = ''
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloadedFilename = this.download
    })
    try {
      renderApp('/invoices/1')
      await userEvent.click(await screen.findByRole('button', { name: 'Download PDF' }))
      expect(authorization).toBe('Bearer access-1')
      expect(accept).toBe('application/pdf')
      expect(URL.createObjectURL).toHaveBeenCalledWith(expect.any(Blob))
      expect(timeout).toHaveBeenCalledWith(expect.any(Function), 1000)
      expect(click).toHaveBeenCalledOnce()
      expect(downloadedFilename).toBe('RE-2026-000001.pdf')
    } finally {
      click.mockRestore()
      timeout.mockRestore()
      if (originalCreate) Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: originalCreate })
      else Reflect.deleteProperty(URL, 'createObjectURL')
      if (originalRevoke) Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: originalRevoke })
      else Reflect.deleteProperty(URL, 'revokeObjectURL')
    }
  })
})
