import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedBooking } from '../mocks/bookingStore'
import { adminUser, mockUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, signIn } from '../test/utils'

beforeEach(() => signIn(adminUser))

const rows = () => screen.getAllByRole('row').slice(1)

function recordQueries() {
  const queries: Record<string, string>[] = []
  server.use(http.get(`${API}/admin/bookings`, ({ request }) => {
    queries.push(Object.fromEntries(new URL(request.url).searchParams))
  }))
  return queries
}

let completed = 0
let booked = 0
function seedTypical() {
  completed = seedBooking({
    resourceId: 1, start: '2026-11-17T09:00:00+01:00', end: '2026-11-17T10:00:00+01:00', status: 'COMPLETED',
    actualStart: '2026-11-17T09:03:00+01:00', actualEnd: '2026-11-17T09:52:00+01:00', endReason: 'CHECK_OUT',
  })
  booked = seedBooking({
    resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other',
  })
}

describe('AdminBookingsPage', () => {
  it('lists the bookings of all users with owner, resource, times, status and actual use', async () => {
    seedTypical()
    const queries = recordQueries()
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { name: 'Bookings' })).toBeInTheDocument()
    expect(queries).toEqual([{ page: '0', size: '20' }])

    expect(rows()).toHaveLength(2)
    // latest start first
    expect(rows()[0]).toHaveTextContent(`#${booked}`)
    expect(rows()[0]).toHaveTextContent('other')
    expect(rows()[0]).toHaveTextContent('other@example.com')
    expect(rows()[0]).toHaveTextContent('Project Room D2.14')
    expect(rows()[0]).toHaveTextContent('Wed, 18 Nov 2026')
    expect(rows()[0]).toHaveTextContent('14:00–15:30')
    expect(rows()[0]).toHaveTextContent('Booked')
    expect(rows()[1]).toHaveTextContent(`#${completed}`)
    expect(rows()[1]).toHaveTextContent(mockUser.username)
    expect(rows()[1]).toHaveTextContent(mockUser.email)
    expect(rows()[1]).toHaveTextContent('Cargo Bike 1')
    expect(rows()[1]).toHaveTextContent('Completed')
    expect(rows()[1]).toHaveTextContent('09:03–09:52')
    expect(rows()[1]).toHaveTextContent('Checked out')
    expect(rows()[1]).toHaveTextContent('CHF 5.00')
    expect(screen.getByText('2 bookings')).toBeInTheDocument()
  })

  it('filters by status, resource and dates', async () => {
    seedTypical()
    const queries = recordQueries()
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    // the resource filter offers the catalog
    await waitFor(() => expect(within(screen.getByLabelText('Resource')).getAllByRole('option')).toHaveLength(4))

    await userEvent.selectOptions(screen.getByLabelText('Status'), 'COMPLETED')
    await userEvent.selectOptions(screen.getByLabelText('Resource'), 'Cargo Bike 1')
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-11-17' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-17' } })
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))

    await waitFor(() => expect(rows()).toHaveLength(1))
    expect(rows()[0]).toHaveTextContent(`#${completed}`)
    expect(queries.at(-1)).toEqual({
      status: 'COMPLETED', resourceId: '1', from: '2026-11-17T00:00:00+01:00', to: '2026-11-18T00:00:00+01:00',
      page: '0', size: '20',
    })

    await userEvent.click(screen.getByRole('button', { name: 'Reset' }))
    await waitFor(() => expect(rows()).toHaveLength(2))
    expect(screen.getByLabelText('Status')).toHaveValue('')
  })

  it('rejects "From" after "To" without a request', async () => {
    const queries = recordQueries()
    renderApp('/admin/bookings')
    await screen.findByText('No bookings found')
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-11-20' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-11-19' } })
    await userEvent.click(screen.getByRole('button', { name: 'Apply filters' }))
    expect(screen.getByRole('alert')).toHaveTextContent('"From" must not be after "To".')
    expect(queries).toHaveLength(1)
  })

  it('pages through the bookings', async () => {
    for (let i = 0; i < 23; i++) {
      const day = String(1 + i).padStart(2, '0')
      seedBooking({ resourceId: 1, start: `2026-12-${day}T09:00:00+01:00`, end: `2026-12-${day}T10:00:00+01:00` })
    }
    const queries = recordQueries()
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    expect(rows()).toHaveLength(20)
    expect(screen.getByText(/23 bookings · Page 1 of 2/)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /Next/ }))
    await waitFor(() => expect(rows()).toHaveLength(3))
    expect(queries.at(-1)).toEqual({ page: '1', size: '20' })
    expect(rows()[2]).toHaveTextContent('Tue, 1 Dec 2026')

    await userEvent.click(screen.getByRole('button', { name: /Previous/ }))
    await waitFor(() => expect(rows()).toHaveLength(20))
    expect(queries.at(-1)).toEqual({ page: '0', size: '20' })
  })

  it('shows the error state and recovers on Retry', async () => {
    let fail = true
    server.use(http.get(`${API}/admin/bookings`, () => (fail ? HttpResponse.text('boom', { status: 500 }) : undefined)))
    renderApp('/admin/bookings')
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong. Please try again.')
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    expect(await screen.findByText('No bookings found')).toBeInTheDocument()
  })

  it('is linked in the admin navigation', async () => {
    renderApp('/admin/bookings')
    const nav = await screen.findByRole('navigation', { name: 'Admin' })
    expect(within(nav).getByRole('link', { name: 'Bookings' })).toHaveAttribute('href', '/admin/bookings')
  })

  it('shows access denied for non-admins, who keep their own bookings page', async () => {
    signIn()
    renderApp('/admin/bookings')
    expect(await screen.findByRole('alert')).toHaveTextContent('This page is only available to administrators.')
    expect(screen.queryByRole('navigation', { name: 'Admin' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'My bookings' })).toHaveAttribute('href', '/bookings')
  })
})
