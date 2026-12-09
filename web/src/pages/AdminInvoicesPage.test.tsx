import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { toast } from 'sonner'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { adminUser, mockUser } from '../mocks/fixtures'
import { resetInvoiceRecords, setInvoiceRecordStatus } from '../mocks/handlers'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => {
  resetInvoiceRecords()
  signIn(adminUser)
})

const rows = () => screen.getAllByRole('row').slice(1)

describe('AdminInvoicesPage', () => {
  it('lists invoice owner data and applies status and user filters', async () => {
    const queries: Record<string, string>[] = []
    server.use(http.get(`${API}/admin/invoices`, ({ request }) => {
      queries.push(Object.fromEntries(new URL(request.url).searchParams))
      return undefined
    }))
    renderApp('/admin/invoices')
    const table = await screen.findByRole('table')
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent('Sam Staff')
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent('staff@example.com')
    expect(within(table).getAllByRole('row')[1]).toHaveTextContent('Cargo Bike 1')

    await userEvent.selectOptions(screen.getByLabelText('Status'), 'DUE')
    fireEvent.change(screen.getByLabelText('User ID'), { target: { value: '2' } })
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))
    await waitFor(() => expect(queries.at(-1)).toEqual({ status: 'DUE', userId: '2', page: '0', size: '20' }))
  })

  it('confirms status changes, sends an authenticated PATCH, and shows a toast', async () => {
    const successToast = vi.spyOn(toast, 'success')
    let authorization: string | null = null
    let body: unknown
    server.use(http.patch(`${API}/admin/invoices/:id`, async ({ request }) => {
      authorization = request.headers.get('Authorization')
      body = await request.json()
      const invoice = setInvoiceRecordStatus(1, (body as { status: 'PAID' }).status)
      return HttpResponse.json(invoice)
    }))
    renderApp('/admin/invoices')
    await screen.findByRole('table')
    await userEvent.selectOptions(screen.getByLabelText('Status for invoice RE-2026-000001'), 'PAID')
    expect(await screen.findByRole('dialog')).toHaveTextContent('will be set to “Paid”')
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Change status' }))
    await waitFor(() => expect(successToast).toHaveBeenCalledWith('Invoice RE-2026-000001 status updated.'))
    expect(authorization).toBe('Bearer access-1')
    expect(body).toEqual({ status: 'PAID' })
    await waitFor(() => expect(within(rows()[0]).getAllByText('Paid')).toHaveLength(2))
  })

  it('shows a clear error if the status update fails', async () => {
    const errorToast = vi.spyOn(toast, 'error')
    server.use(http.patch(`${API}/admin/invoices/:id`, () => HttpResponse.json(
      { code: 'VALIDATION_ERROR', detail: 'Status update rejected.' }, { status: 400 },
    )))
    renderApp('/admin/invoices')
    await screen.findByRole('table')
    await userEvent.selectOptions(screen.getByLabelText('Status for invoice RE-2026-000001'), 'PENDING')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Change status' }))
    await waitFor(() => expect(errorToast).toHaveBeenCalledWith('Status update rejected.'))
  })

  it('denies access to a regular user', async () => {
    signIn(mockUser)
    renderApp('/admin/invoices')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
  })
})
