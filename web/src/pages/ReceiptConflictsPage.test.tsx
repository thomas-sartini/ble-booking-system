import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedConflict } from '../mocks/bleStore'
import { adminUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

const R1 = '0b9f6a52-3c1e-4d7a-8e2f-1a2b3c4d5e6f'
const R2 = '5e1d2c3b-4a59-4687-9a8b-7c6d5e4f3a2b'

const rows = () => screen.getAllByRole('row').slice(1)

function seedTypical() {
  seedConflict({ receiptId: R1, tid: 7, en: 42, act: 'AUTO_END', bid: 3, reason: 'AUTO_END', receivedAt: '2026-11-26T13:00:00Z' })
  seedConflict({ receiptId: R2, tid: 7, en: 43, act: 'CHECK_IN', bid: 4, reason: 'WRONG_DEVICE', receivedAt: '2026-11-26T14:00:00Z' })
}

async function openConflicts() {
  renderApp('/admin/receipt-conflicts')
  return screen.findByRole('table')
}

describe('ReceiptConflictsPage', () => {
  it('requests status=OPEN and lists conflicts with booking link and reason', async () => {
    seedTypical()
    const statuses: (string | null)[] = []
    server.use(http.get(`${API}/admin/receipt-conflicts`, ({ request }) => {
      statuses.push(new URL(request.url).searchParams.get('status'))
    }))
    await openConflicts()
    expect(statuses).toEqual(['OPEN'])
    expect(screen.getByRole('heading', { name: 'Receipt conflicts' })).toBeInTheDocument()
    expect(rows()).toHaveLength(2)
    expect(within(rows()[0]).getByRole('link', { name: 'Booking #3' })).toHaveAttribute('href', '/bookings/3')
    expect(rows()[0]).toHaveTextContent('Thu, 26 Nov 2026, 14:00')
    expect(rows()[0]).toHaveTextContent('Auto end')
    expect(rows()[0]).toHaveTextContent('Terminal #7, event 42')
    expect(rows()[0]).toHaveTextContent('The terminal ended the loan itself.')
    expect(rows()[1]).toHaveTextContent('Check-in')
    expect(rows()[1]).toHaveTextContent('Wrong device')
  })

  it('shows the empty state', async () => {
    renderApp('/admin/receipt-conflicts')
    expect(await screen.findByText('No open conflicts')).toBeInTheDocument()
  })

  it('shows access denied for non-admins', async () => {
    signIn()
    renderApp('/admin/receipt-conflicts')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
  })

  it('shows the error state and recovers on Retry', async () => {
    let fail = true
    server.use(http.get(`${API}/admin/receipt-conflicts`, () => (fail ? HttpResponse.text('boom', { status: 500 }) : undefined)))
    renderApp('/admin/receipt-conflicts')
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText('No open conflicts')).toBeInTheDocument()
  })
})

describe('mark resolved', () => {
  const openDialog = async () => {
    await openConflicts()
    await userEvent.click(within(rows()[0]).getByRole('button', { name: /^Mark conflict of booking #3/ }))
    return screen.findByRole('dialog')
  }

  it('requires a note, then posts it and removes the conflict from the list', async () => {
    seedTypical()
    const posted: { id: string; body: unknown }[] = []
    server.use(http.post(`${API}/admin/receipt-conflicts/:id/resolve`, async ({ params, request }) => {
      posted.push({ id: String(params.id), body: await request.clone().json() })
    }))
    const dialog = await openDialog()
    expect(dialog).toHaveTextContent('Booking #3, Auto end from terminal #7 (event 42).')

    await userEvent.click(within(dialog).getByRole('button', { name: 'Mark resolved' }))
    expect(within(dialog).getByText('Please describe how the conflict was handled.')).toBeInTheDocument()
    expect(posted).toEqual([])

    await userEvent.type(within(dialog).getByLabelText('Note'), '  Checked with the user, bike returned.  ')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Mark resolved' }))
    expect(await screen.findByText('Conflict marked as resolved.')).toBeInTheDocument()
    expect(posted).toEqual([{ id: R1, body: { note: 'Checked with the user, bike returned.' } }])
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('Booking #4')
  })

  it('closes, explains and refreshes when the conflict is gone (404)', async () => {
    seedTypical()
    server.use(http.post(`${API}/admin/receipt-conflicts/:id/resolve`, () =>
      HttpResponse.json({ code: 'NOT_FOUND' }, { status: 404 })))
    const dialog = await openDialog()
    await userEvent.type(within(dialog).getByLabelText('Note'), 'done')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Mark resolved' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This conflict is no longer open.')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('keeps the dialog and the note on a VALIDATION_ERROR', async () => {
    seedTypical()
    server.use(http.post(`${API}/admin/receipt-conflicts/:id/resolve`, () =>
      HttpResponse.json({ code: 'VALIDATION_ERROR', detail: 'note must be at most 500 characters.' }, { status: 400 })))
    const dialog = await openDialog()
    await userEvent.type(within(dialog).getByLabelText('Note'), 'done')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Mark resolved' }))
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('note must be at most 500 characters.')
    expect(within(dialog).getByLabelText('Note')).toHaveValue('done')
  })

  it('does not post twice on a double click', async () => {
    seedTypical()
    let posts = 0
    server.use(http.post(`${API}/admin/receipt-conflicts/:id/resolve`, async () => {
      posts++
      await delay(100)
      return HttpResponse.json({})
    }))
    const dialog = await openDialog()
    await userEvent.type(within(dialog).getByLabelText('Note'), 'done')
    const confirm = within(dialog).getByRole('button', { name: 'Mark resolved' })
    await userEvent.dblClick(confirm)
    expect(confirm).toBeDisabled()
    await screen.findByText('Conflict marked as resolved.')
    expect(posts).toBe(1)
  })
})
