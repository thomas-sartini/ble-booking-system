import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedAuditEntry } from '../mocks/auditStore'
import { adminUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

const rows = () => screen.getAllByRole('row').slice(1)

/** Records the query of every GET /admin/audit-log; the default handler still answers. */
function recordQueries() {
  const queries: Record<string, string>[] = []
  server.use(http.get(`${API}/admin/audit-log`, ({ request }) => {
    queries.push(Object.fromEntries(new URL(request.url).searchParams))
  }))
  return queries
}

function seedTypical() {
  seedAuditEntry({
    action: 'TERMINAL_REGISTERED', timestamp: '2026-11-26T13:00:00Z', actorId: 1, actorUsername: 'admin',
    targetEntity: 'TERMINAL', targetId: 7, outcome: 'SUCCESS', details: { resourceId: 3 },
  })
  seedAuditEntry({
    action: 'RECEIPT_REJECTED', timestamp: '2026-11-27T09:30:00Z', actorId: 5, actorUsername: 'alice',
    targetEntity: 'TERMINAL', targetId: 7, outcome: 'SECURITY', details: { reason: 'BAD_SIGNATURE' },
  })
  seedAuditEntry({ action: 'BOOKING_AUTO_ENDED', timestamp: '2026-11-25T08:00:00Z', targetEntity: 'BOOKING', targetId: 42, outcome: 'WARNING' })
}

describe('AuditLogPage', () => {
  it('lists the entries newest first with time, actor, action, target, outcome and details', async () => {
    seedTypical()
    const queries = recordQueries()
    renderApp('/admin/audit-log')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { name: 'Audit log' })).toBeInTheDocument()
    expect(queries).toEqual([{ page: '0', size: '20' }])
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent))
      .toEqual(['Time', 'Actor', 'Action', 'Target', 'Outcome', 'Details'])

    expect(rows()).toHaveLength(3)
    expect(rows()[0]).toHaveTextContent('Fri, 27 Nov 2026, 10:30')
    expect(rows()[0]).toHaveTextContent('alice')
    expect(rows()[0]).toHaveTextContent('User #5')
    expect(rows()[0]).toHaveTextContent('RECEIPT_REJECTED')
    expect(rows()[0]).toHaveTextContent('TERMINAL #7')
    expect(rows()[0]).toHaveTextContent('Security')
    expect(rows()[0]).toHaveTextContent('reasonBAD_SIGNATURE')
    expect(rows()[1]).toHaveTextContent('TERMINAL_REGISTERED')
    expect(rows()[1]).toHaveTextContent('resourceId3')
    expect(rows()[2]).toHaveTextContent('System')
    expect(rows()[2]).toHaveTextContent('BOOKING #42')
    expect(rows()[2]).toHaveTextContent('Warning')
    expect(screen.getByText('3 entries')).toBeInTheDocument()
  })

  it('sends the filters and shows only matching entries', async () => {
    seedTypical()
    const queries = recordQueries()
    renderApp('/admin/audit-log')
    await screen.findByRole('table')

    await userEvent.type(screen.getByLabelText('Action'), 'terminal_registered')
    await userEvent.selectOptions(screen.getByLabelText('Outcome'), 'SUCCESS')
    await userEvent.type(screen.getByLabelText('Actor ID'), '1')
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-11-26' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-26' } })
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))

    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('TERMINAL_REGISTERED')
    expect(queries.at(-1)).toEqual({
      action: 'TERMINAL_REGISTERED', outcome: 'SUCCESS', actorId: '1',
      from: '2026-11-26T00:00:00+01:00', to: '2026-11-27T00:00:00+01:00', page: '0', size: '20',
    })
  })

  it('rejects "From" after "To" without a request', async () => {
    const queries = recordQueries()
    renderApp('/admin/audit-log')
    await screen.findByText('No audit entries')
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-11-27' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-26' } })
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))
    expect(screen.getByRole('alert')).toHaveTextContent('"From" must not be after "To".')
    expect(queries).toHaveLength(1)
  })

  it('pages through the entries', async () => {
    for (let i = 0; i < 25; i++) {
      seedAuditEntry({ action: `ACTION_${i}`, timestamp: new Date(Date.UTC(2026, 10, 1, 0, i)).toISOString() })
    }
    const queries = recordQueries()
    renderApp('/admin/audit-log')
    await screen.findByRole('table')
    expect(rows()).toHaveLength(20)
    expect(rows()[0]).toHaveTextContent('ACTION_24')
    expect(screen.getByText(/25 entries · Page 1 of 2/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Previous/ })).toBeDisabled()

    await userEvent.click(screen.getByRole('button', { name: /Next/ }))
    await waitFor(() => expect(rows()).toHaveLength(5))
    expect(rows()[4]).toHaveTextContent('ACTION_0')
    expect(queries.at(-1)).toEqual({ page: '1', size: '20' })
    expect(screen.getByText(/Page 2 of 2/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Next/ })).toBeDisabled()
  })

  it('shows the empty state with a reset when filters match nothing', async () => {
    seedTypical()
    renderApp('/admin/audit-log')
    await screen.findByRole('table')
    await userEvent.type(screen.getByLabelText('Action'), 'NOTHING')
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))
    expect(await screen.findByText('No audit entries')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Reset filters' }))
    await waitFor(() => expect(rows()).toHaveLength(3))
    expect(screen.getByLabelText('Action')).toHaveValue('')
  })

  it('shows the error state and recovers on Retry', async () => {
    let fail = true
    server.use(http.get(`${API}/admin/audit-log`, () => (fail ? HttpResponse.text('boom', { status: 500 }) : undefined)))
    renderApp('/admin/audit-log')
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText('No audit entries')).toBeInTheDocument()
  })

  it('is linked in the admin navigation', async () => {
    renderApp('/admin/audit-log')
    const nav = await screen.findByRole('navigation', { name: 'Admin' })
    expect(within(nav).getByRole('link', { name: 'Audit log' })).toHaveAttribute('href', '/admin/audit-log')
  })

  it('shows access denied for non-admins', async () => {
    signIn()
    renderApp('/admin/audit-log')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
  })
})
