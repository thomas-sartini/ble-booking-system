import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { MOCK_BACKEND_KEY, seedTerminal } from '../mocks/bleStore'
import { adminUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

const VALID_KEY = `BA${'A'.repeat(85)}`

beforeEach(() => signIn(adminUser))

const rows = () => screen.getAllByRole('row').slice(1)

async function openTerminals() {
  renderApp('/admin/terminals')
  return screen.findByRole('table')
}

describe('TerminalsPage', () => {
  it('lists terminals with resource, status, last event and last sync', async () => {
    seedTerminal({ resourceId: 1, lastEventNumber: 42, lastReceiptAt: '2026-11-26T13:00:00Z', createdAt: '2026-11-01T08:00:00Z' })
    seedTerminal({ resourceId: 2, status: 'INACTIVE', createdAt: '2026-11-02T08:00:00Z' })
    seedTerminal({ resourceId: 3, status: 'REMOVED', createdAt: '2026-10-02T08:00:00Z' })
    await openTerminals()
    expect(screen.getByRole('heading', { name: 'Terminals' })).toBeInTheDocument()
    expect(rows()).toHaveLength(3)
    expect(rows()[0]).toHaveTextContent('#1')
    expect(rows()[0]).toHaveTextContent('Cargo Bike 1')
    expect(rows()[0]).toHaveTextContent('Active')
    expect(rows()[0]).toHaveTextContent('42')
    expect(rows()[0]).toHaveTextContent('Thu, 26 Nov 2026, 14:00')
    expect(within(rows()[0]).getByRole('button', { name: 'Deactivate terminal #1' })).toBeInTheDocument()
    expect(rows()[1]).toHaveTextContent('Project Room D2.14')
    expect(rows()[1]).toHaveTextContent('Inactive')
    expect(rows()[1]).toHaveTextContent('Never')
    expect(within(rows()[1]).getByRole('button', { name: 'Activate terminal #2' })).toBeInTheDocument()
    expect(rows()[2]).toHaveTextContent('Removed')
    expect(within(rows()[2]).queryByRole('button')).not.toBeInTheDocument() // REMOVED is final
  })

  it('shows the empty state', async () => {
    renderApp('/admin/terminals')
    expect(await screen.findByText('No terminals registered')).toBeInTheDocument()
  })

  it('shows access denied for non-admins without calling the API', async () => {
    signIn() // staff
    let calls = 0
    server.use(http.get(`${API}/admin/terminals`, () => { calls++ }))
    renderApp('/admin/terminals')
    expect(await screen.findByRole('alert')).toHaveTextContent('Access denied')
    expect(screen.getByRole('alert')).toHaveTextContent('This page is only available to administrators.')
    expect(calls).toBe(0)
    expect(screen.queryByRole('navigation', { name: 'Admin' })).not.toBeInTheDocument()
  })

  it('shows the admin text when the API answers 403', async () => {
    server.use(http.get(`${API}/admin/terminals`, () => HttpResponse.json({ code: 'FORBIDDEN' }, { status: 403 })))
    renderApp('/admin/terminals')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
  })

  it('is linked from the Admin navigation for admins', async () => {
    renderApp('/resources')
    const nav = await screen.findByRole('navigation', { name: 'Admin' })
    expect(within(nav).getByRole('link', { name: 'Terminals' })).toHaveAttribute('href', '/admin/terminals')
    expect(within(nav).getByRole('link', { name: 'Receipt conflicts' })).toHaveAttribute('href', '/admin/receipt-conflicts')
  })
})

describe('register terminal', () => {
  it('sends resource and key, shows the provisioning bundle once and copies it', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.use(http.post(`${API}/admin/terminals`, async ({ request }) => { bodies.push(await request.clone().json()) }))
    renderApp('/admin/terminals')
    await user.click(await screen.findByRole('button', { name: 'Register terminal' }))
    await user.selectOptions(screen.getByLabelText('Resource'), 'Cargo Bike 1')
    await user.type(screen.getByLabelText('Public key'), `  ${VALID_KEY} `)
    await user.click(screen.getByRole('button', { name: 'Register terminal' }))

    expect(await screen.findByText('Terminal #1 registered')).toBeInTheDocument()
    expect(bodies).toEqual([{ resourceId: 1, publicKey: VALID_KEY }]) // trimmed
    expect(screen.getByText('Shown only once')).toBeInTheDocument()
    const bundle = JSON.parse(screen.getByLabelText('Provisioning bundle').textContent!)
    expect(bundle).toMatchObject({ terminalId: 1, resourceId: 1, backendKeys: [MOCK_BACKEND_KEY] })
    expect(typeof bundle.time).toBe('number')

    await user.click(screen.getByRole('button', { name: 'Copy bundle' }))
    expect(await screen.findByText('Provisioning bundle copied.')).toBeInTheDocument()
    expect(JSON.parse(await navigator.clipboard.readText())).toEqual(bundle)

    // The new terminal is listed; after Done the bundle is gone for good.
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('Cargo Bike 1')
    await user.click(screen.getByRole('button', { name: 'Done' }))
    expect(screen.queryByLabelText('Provisioning bundle')).not.toBeInTheDocument()
  })

  it('validates the form before sending', async () => {
    let posts = 0
    server.use(http.post(`${API}/admin/terminals`, () => { posts++ }))
    renderApp('/admin/terminals')
    await userEvent.click(await screen.findByRole('button', { name: 'Register terminal' }))
    await userEvent.click(screen.getByRole('button', { name: 'Register terminal' }))
    expect(screen.getByText('Choose a resource.')).toBeInTheDocument()
    expect(screen.getByText('Paste the public key shown by the terminal.')).toBeInTheDocument()
    expect(screen.getByLabelText('Public key')).toHaveAttribute('aria-invalid', 'true')
    expect(posts).toBe(0)
  })

  it('does not offer resources that already have a terminal', async () => {
    seedTerminal({ resourceId: 1 })
    seedTerminal({ resourceId: 2, status: 'REMOVED' })
    await openTerminals()
    await userEvent.click(screen.getByRole('button', { name: 'Register terminal' }))
    expect(screen.getByRole('option', { name: 'Cargo Bike 1 (has a terminal)' })).toBeDisabled()
    expect(screen.getByRole('option', { name: 'Project Room D2.14' })).toBeEnabled() // only a REMOVED one
  })

  it('shows TERMINAL_EXISTS in the form', async () => {
    server.use(http.post(`${API}/admin/terminals`, () =>
      HttpResponse.json({ code: 'TERMINAL_EXISTS', detail: 'ignored' }, { status: 409 })))
    renderApp('/admin/terminals')
    await userEvent.click(await screen.findByRole('button', { name: 'Register terminal' }))
    await userEvent.selectOptions(screen.getByLabelText('Resource'), 'Cargo Bike 1')
    await userEvent.type(screen.getByLabelText('Public key'), VALID_KEY)
    await userEvent.click(screen.getByRole('button', { name: 'Register terminal' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'This resource already has a terminal. Remove the old terminal first.',
    )
    expect(screen.queryByLabelText('Provisioning bundle')).not.toBeInTheDocument()
  })

  it('shows the VALIDATION_ERROR detail for an invalid key', async () => {
    renderApp('/admin/terminals')
    await userEvent.click(await screen.findByRole('button', { name: 'Register terminal' }))
    await userEvent.selectOptions(screen.getByLabelText('Resource'), '3D Printer Lab')
    await userEvent.type(screen.getByLabelText('Public key'), 'not-a-key')
    await userEvent.click(screen.getByRole('button', { name: 'Register terminal' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('publicKey must be a P-256 public key (b64u, 87 chars).')
  })

  it('closes the form on Cancel', async () => {
    renderApp('/admin/terminals')
    await userEvent.click(await screen.findByRole('button', { name: 'Register terminal' }))
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByLabelText('Public key')).not.toBeInTheDocument()
  })
})

describe('status change', () => {
  it('deactivates and reactivates with PATCH', async () => {
    seedTerminal({ resourceId: 1 })
    const statuses: unknown[] = []
    server.use(http.patch(`${API}/admin/terminals/:id`, async ({ request }) => {
      statuses.push(((await request.clone().json()) as { status: string }).status)
    }))
    await openTerminals()
    await userEvent.click(screen.getByRole('button', { name: 'Deactivate terminal #1' }))
    expect(await screen.findByText('Terminal #1 is now inactive.')).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('button', { name: 'Activate terminal #1' }))
    expect(await screen.findByText('Terminal #1 is now active.')).toBeInTheDocument()
    expect(statuses).toEqual(['INACTIVE', 'ACTIVE'])
  })

  it('removes only after a warning, which says that it is final', async () => {
    seedTerminal({ resourceId: 1 })
    let patches = 0
    server.use(http.patch(`${API}/admin/terminals/:id`, () => { patches++ }))
    await openTerminals()
    await userEvent.click(screen.getByRole('button', { name: 'Remove terminal #1' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Remove terminal #1?')
    expect(dialog).toHaveTextContent('This is final and cannot be undone.')
    expect(dialog).toHaveTextContent('receipts from this terminal are rejected')

    await userEvent.click(within(dialog).getByRole('button', { name: 'Keep terminal' }))
    expect(patches).toBe(0)

    await userEvent.click(screen.getByRole('button', { name: 'Remove terminal #1' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, remove terminal' }))
    expect(await screen.findByText('Terminal #1 is now removed.')).toBeInTheDocument()
    expect(patches).toBe(1)
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(rows()[0]).toHaveTextContent('Removed'))
    expect(within(rows()[0]).queryByRole('button')).not.toBeInTheDocument()
  })

  it('shows a VALIDATION_ERROR in the dialog', async () => {
    seedTerminal({ resourceId: 1 })
    server.use(http.patch(`${API}/admin/terminals/:id`, () =>
      HttpResponse.json({ code: 'VALIDATION_ERROR', detail: 'A removed terminal cannot change its status.' }, { status: 400 })))
    await openTerminals()
    await userEvent.click(screen.getByRole('button', { name: 'Remove terminal #1' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, remove terminal' }))
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('A removed terminal cannot change its status.')
  })

  it('explains and refreshes when the terminal is gone (404)', async () => {
    seedTerminal({ resourceId: 1 })
    server.use(http.patch(`${API}/admin/terminals/:id`, () => HttpResponse.json({ code: 'NOT_FOUND' }, { status: 404 })))
    await openTerminals()
    await userEvent.click(screen.getByRole('button', { name: 'Deactivate terminal #1' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This terminal no longer exists.')
  })

  it('disables the row actions while a change runs', async () => {
    seedTerminal({ resourceId: 1 })
    let patches = 0
    server.use(http.patch(`${API}/admin/terminals/:id`, async () => { patches++; await delay(100) }))
    await openTerminals()
    const button = screen.getByRole('button', { name: 'Deactivate terminal #1' })
    await userEvent.dblClick(button)
    expect(button).toBeDisabled()
    await screen.findByText('Terminal #1 is now inactive.')
    expect(patches).toBe(1)
  })
})
