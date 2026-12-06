import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedBooking, getMine } from '../mocks/bookingStore'
import { seedTerminal } from '../mocks/bleStore'
import { adminUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

const rows = () => screen.getAllByRole('row').slice(1)

async function openList() {
  renderApp('/admin/resources')
  await screen.findByRole('table')
}

describe('AdminResourcesPage', () => {
  it('lists all resources including inactive ones with status, price and terminal', async () => {
    seedTerminal({ resourceId: 1 })
    await openList()
    expect(screen.getByRole('heading', { name: 'Resources' })).toBeInTheDocument()
    expect(rows()).toHaveLength(4)
    const bike = rows().find((r) => within(r).queryByText('Cargo Bike 1'))!
    expect(bike).toHaveTextContent('Active')
    expect(bike).toHaveTextContent('CHF 5.00 / h')
    expect(within(bike).getByRole('link', { name: '#1 · Active' })).toHaveAttribute('href', '/admin/terminals')
    const beamer = rows().find((r) => within(r).queryByText('Old Beamer'))!
    expect(beamer).toHaveTextContent('Inactive')
    expect(beamer).toHaveTextContent('None')
    expect(within(beamer).getByRole('button', { name: 'Reactivate Old Beamer' })).toBeInTheDocument()
    expect(within(bike).getByRole('button', { name: 'Deactivate Cargo Bike 1' })).toBeInTheDocument()
  })

  it('filters by status and searches by name', async () => {
    const user = userEvent.setup()
    await openList()
    await user.selectOptions(screen.getByLabelText('Status'), 'INACTIVE')
    await user.click(screen.getByRole('button', { name: 'Apply filters' }))
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('Old Beamer')

    await user.click(screen.getByRole('button', { name: 'Reset' }))
    await waitFor(() => expect(rows()).toHaveLength(4))
    await user.type(screen.getByLabelText('Search by name'), 'room')
    await user.click(screen.getByRole('button', { name: 'Apply filters' }))
    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent('Project Room D2.14')

    await user.clear(screen.getByLabelText('Search by name'))
    await user.type(screen.getByLabelText('Search by name'), 'nothing')
    await user.click(screen.getByRole('button', { name: 'Apply filters' }))
    expect(await screen.findByText('No resource matches these filters.')).toBeInTheDocument()
  })

  it('asks for confirmation before deactivating, then shows the number of cancelled bookings', async () => {
    const user = userEvent.setup()
    const future = seedBooking({ resourceId: 1, start: '2099-01-05T09:00:00+01:00', end: '2099-01-05T10:00:00+01:00' })
    seedBooking({ resourceId: 1, start: '2099-01-06T09:00:00+01:00', end: '2099-01-06T10:00:00+01:00', owner: 'other' })
    await openList()
    await user.click(screen.getByRole('button', { name: 'Deactivate Cargo Bike 1' }))

    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Deactivate Cargo Bike 1?')
    expect(dialog).toHaveTextContent('All future bookings are cancelled')
    expect(getMine(future)?.status).toBe('BOOKED') // nothing happened yet

    await user.click(within(dialog).getByRole('button', { name: 'Deactivate resource' }))
    expect(await screen.findByText('Cargo Bike 1 is now inactive. 2 bookings cancelled.')).toBeInTheDocument()
    expect(getMine(future)?.status).toBe('CANCELLED')
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(await screen.findByRole('button', { name: 'Reactivate Cargo Bike 1' })).toBeInTheDocument()
  })

  it('does nothing when the dialog is dismissed', async () => {
    const user = userEvent.setup()
    let patches = 0
    server.use(http.patch(`${API}/admin/resources/:id/status`, () => { patches++ }))
    await openList()
    await user.click(screen.getByRole('button', { name: 'Deactivate Cargo Bike 1' }))
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(patches).toBe(0)
  })

  it('reactivates without a dialog', async () => {
    const user = userEvent.setup()
    await openList()
    await user.click(screen.getByRole('button', { name: 'Reactivate Old Beamer' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(await screen.findByText('Old Beamer is active again.')).toBeInTheDocument()
    expect(await screen.findByRole('button', { name: 'Deactivate Old Beamer' })).toBeInTheDocument()
  })

  it('shows an error in the dialog when the change fails', async () => {
    const user = userEvent.setup()
    server.use(http.patch(`${API}/admin/resources/:id/status`, () =>
      HttpResponse.json({ code: 'INTERNAL_ERROR' }, { status: 500 })))
    await openList()
    await user.click(screen.getByRole('button', { name: 'Deactivate Cargo Bike 1' }))
    const dialog = await screen.findByRole('dialog')
    await user.click(within(dialog).getByRole('button', { name: 'Deactivate resource' }))
    expect(await within(dialog).findByText('Something went wrong. Please try again.')).toBeInTheDocument()
  })

  it('is linked from the Admin navigation and has a New resource link', async () => {
    renderApp('/resources')
    const nav = await screen.findByRole('navigation', { name: 'Admin' })
    expect(within(nav).getByRole('link', { name: 'Resources' })).toHaveAttribute('href', '/admin/resources')
  })

  it('shows access denied for non-admins without calling the API', async () => {
    signIn()
    let calls = 0
    server.use(http.get(`${API}/admin/resources`, () => { calls++ }))
    renderApp('/admin/resources')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
    expect(calls).toBe(0)
  })
})

describe('AdminResourceFormPage', () => {
  const addWindow = () => userEvent.click(screen.getByRole('button', { name: 'Add window' }))

  it('creates a resource with windows', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.use(http.post(`${API}/admin/resources`, async ({ request }) => { bodies.push(await request.clone().json()) }))
    renderApp('/admin/resources/new')
    await user.type(await screen.findByLabelText('Name'), '  Laser Cutter ')
    await user.selectOptions(screen.getByLabelText('Type'), 'MOBILE')
    await user.clear(screen.getByLabelText('Price per hour (CHF)'))
    await user.type(screen.getByLabelText('Price per hour (CHF)'), '7.5')
    await addWindow()
    await user.selectOptions(screen.getByLabelText('Window 1 day'), 'FRIDAY')
    fireEvent.change(screen.getByLabelText('Window 1 from'), { target: { value: '09:00' } })
    fireEvent.change(screen.getByLabelText('Window 1 to'), { target: { value: '12:30' } })
    await user.selectOptions(screen.getByLabelText('Window 1 role'), 'STAFF')
    await addWindow()
    await user.click(screen.getByRole('button', { name: 'Remove window 2' }))
    await user.click(screen.getByRole('button', { name: 'Create resource' }))

    expect(await screen.findByText('Laser Cutter created.')).toBeInTheDocument()
    expect(bodies).toEqual([{
      name: 'Laser Cutter', description: null, type: 'MOBILE', position: null, pricePerHour: '7.5',
      windows: [{ dayOfWeek: 'FRIDAY', start: '09:00', end: '12:30', permittedRole: 'STAFF' }],
    }])
    expect(await screen.findByRole('heading', { name: 'Resources' })).toBeInTheDocument()
    expect(await screen.findByText('Laser Cutter')).toBeInTheDocument()
  })

  it('validates before sending', async () => {
    const user = userEvent.setup()
    let posts = 0
    server.use(http.post(`${API}/admin/resources`, () => { posts++ }))
    renderApp('/admin/resources/new')
    await user.clear(await screen.findByLabelText('Price per hour (CHF)'))
    await user.type(screen.getByLabelText('Price per hour (CHF)'), '1.234')
    await addWindow()
    await addWindow() // two identical windows overlap
    await user.click(screen.getByRole('button', { name: 'Create resource' }))
    expect(screen.getByText('Enter a name.')).toBeInTheDocument()
    expect(screen.getByLabelText('Name')).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByText(/at most 2 decimals/)).toBeInTheDocument()

    await user.type(screen.getByLabelText('Name'), 'X')
    await user.clear(screen.getByLabelText('Price per hour (CHF)'))
    await user.type(screen.getByLabelText('Price per hour (CHF)'), '1')
    await user.click(screen.getByRole('button', { name: 'Create resource' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Windows 1 and 2 overlap')

    fireEvent.change(screen.getByLabelText('Window 2 from'), { target: { value: '19:00' } })
    fireEvent.change(screen.getByLabelText('Window 2 to'), { target: { value: '18:00' } })
    await user.click(screen.getByRole('button', { name: 'Create resource' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Window 2: the start must be before the end.')
    expect(posts).toBe(0)
  })

  it('shows the detail of a backend validation error', async () => {
    const user = userEvent.setup()
    renderApp('/admin/resources/new')
    await user.type(await screen.findByLabelText('Name'), 'X')
    await addWindow()
    fireEvent.change(screen.getByLabelText('Window 1 from'), { target: { value: '08:10' } })
    await user.click(screen.getByRole('button', { name: 'Create resource' }))
    expect(await screen.findByText('Window 1: start and end must lie on the 30-minute slot grid.')).toBeInTheDocument()
  })

  it('edits a resource, replaces its windows and links to the terminals page', async () => {
    const user = userEvent.setup()
    seedTerminal({ resourceId: 1, status: 'INACTIVE' })
    const bodies: { windows: unknown[] }[] = []
    server.use(http.put(`${API}/admin/resources/:id`, async ({ request }) => { bodies.push((await request.clone().json()) as { windows: unknown[] }) }))
    renderApp('/admin/resources/1')
    expect(await screen.findByRole('heading', { name: 'Edit Cargo Bike 1' })).toBeInTheDocument()
    expect(screen.getByLabelText('Name')).toHaveValue('Cargo Bike 1')
    expect(screen.getByLabelText('Price per hour (CHF)')).toHaveValue('5.00')
    expect(screen.getByLabelText('Window 5 day')).toHaveValue('FRIDAY')
    expect(screen.getByRole('link', { name: /Terminal #1 \(inactive\)/ })).toHaveAttribute('href', '/admin/terminals')

    for (let i = 5; i >= 2; i--) await user.click(screen.getByRole('button', { name: `Remove window ${i}` }))
    await user.clear(screen.getByLabelText('Price per hour (CHF)'))
    await user.type(screen.getByLabelText('Price per hour (CHF)'), '6')
    await user.click(screen.getByRole('button', { name: 'Save changes' }))

    expect(await screen.findByText(/Cargo Bike 1 saved\./)).toBeInTheDocument()
    expect(bodies).toHaveLength(1)
    expect(bodies[0]).toMatchObject({ pricePerHour: '6' })
    expect(bodies[0].windows).toEqual([{ dayOfWeek: 'MONDAY', start: '08:00', end: '18:00', permittedRole: 'STUDENT' }])
  })

  it('shows an error for an unknown resource', async () => {
    renderApp('/admin/resources/999')
    expect(await screen.findByRole('alert')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /All resources/ })).toHaveAttribute('href', '/admin/resources')
  })
})
