import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { lockBooking, seedBooking } from '../mocks/bookingStore'
import { adminUser, mockUser } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, setNow, signIn } from '../test/utils'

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

describe('AdminBookingsPage cancel', () => {
  // now: Monday 2026-11-16 10:00 Zurich
  beforeEach(() => setNow())

  const cancelButton = (row: HTMLElement) => within(row).queryByRole('button', { name: /^Cancel booking #/ })

  it('offers Cancel booking only for BOOKED bookings before start − 10 min', async () => {
    const open = seedBooking({ resourceId: 1, start: '2026-11-16T10:11:00+01:00', end: '2026-11-16T11:00:00+01:00', owner: 'other' })
    const cutoff = seedBooking({ resourceId: 1, start: '2026-11-16T10:10:00+01:00', end: '2026-11-16T11:00:00+01:00', owner: 'other' })
    const checkedIn = seedBooking({
      resourceId: 2, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00', status: 'CHECKED_IN',
    })
    const cancelled = seedBooking({
      resourceId: 2, start: '2026-11-18T10:00:00+01:00', end: '2026-11-18T11:00:00+01:00', status: 'CANCELLED',
    })
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    const row = (id: number) => rows().find((r) => r.textContent?.includes(`#${id}`))!
    expect(cancelButton(row(open))).toBeInTheDocument()
    expect(cancelButton(row(cutoff))).not.toBeInTheDocument()
    expect(cancelButton(row(checkedIn))).not.toBeInTheDocument()
    expect(cancelButton(row(cancelled))).not.toBeInTheDocument()
  })

  it('confirms with resource, owner and time, cancels, reloads and shows CANCELLED', async () => {
    const id = seedBooking({ resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other' })
    const posts: string[] = []
    server.use(http.post(`${API}/admin/bookings/:id/cancel`, ({ params }) => {
      posts.push(String(params.id))
      return undefined // the mock store handles it and answers 204
    }))
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    await userEvent.click(cancelButton(rows()[0])!)

    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent('Cancel this booking?')
    expect(dialog).toHaveTextContent('Project Room D2.14')
    expect(dialog).toHaveTextContent('other (other@example.com)')
    expect(dialog).toHaveTextContent('Wed, 18 Nov 2026')
    expect(dialog).toHaveTextContent('14:00–15:30')
    expect(posts).toEqual([]) // nothing sent before confirming

    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, cancel booking' }))
    expect(await screen.findByText(`Booking #${id} cancelled. The owner is notified by email.`)).toBeInTheDocument()
    expect(posts).toEqual([String(id)])
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    await waitFor(() => expect(rows()[0]).toHaveTextContent('Cancelled'))
    expect(cancelButton(rows()[0])).not.toBeInTheDocument()
  })

  it('does nothing when the admin keeps the booking', async () => {
    seedBooking({ resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other' })
    let posts = 0
    server.use(http.post(`${API}/admin/bookings/:id/cancel`, () => { posts += 1; return undefined }))
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    await userEvent.click(cancelButton(rows()[0])!)
    await userEvent.click(await screen.findByRole('button', { name: 'Keep booking' }))
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    expect(posts).toBe(0)
    expect(rows()[0]).toHaveTextContent('Booked')
  })

  it.each([
    ['CHANGE_WINDOW_CLOSED', 409, 'The check-in window has opened, the booking can no longer be changed.'],
    ['INVALID_STATUS', 409, 'This booking can no longer be cancelled.'],
    ['NOT_FOUND', 404, 'This resource or booking is not available.'],
  ])('closes the dialog on %s, explains and reloads the list', async (code, status, expected) => {
    seedBooking({ resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other' })
    let lists = 0
    server.use(
      http.get(`${API}/admin/bookings`, () => { lists += 1; return undefined }),
      http.post(`${API}/admin/bookings/:id/cancel`, () => HttpResponse.json({ code }, { status })),
    )
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    await userEvent.click(cancelButton(rows()[0])!)
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, cancel booking' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(expected)
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    await waitFor(() => expect(lists).toBe(2))
  })

  it('shows the server refusal of a locked booking (checked in after the list loaded)', async () => {
    const id = seedBooking({ resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other' })
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    lockBooking(id)
    await userEvent.click(cancelButton(rows()[0])!)
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, cancel booking' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This booking can no longer be cancelled.')
  })

  it('keeps the dialog with the admin-only message on 403 and with the generic one on other errors', async () => {
    seedBooking({ resourceId: 2, start: '2026-11-18T14:00:00+01:00', end: '2026-11-18T15:30:00+01:00', owner: 'other' })
    let status = 403
    server.use(http.post(`${API}/admin/bookings/:id/cancel`, () =>
      status === 403 ? HttpResponse.json({ code: 'FORBIDDEN' }, { status }) : HttpResponse.text('boom', { status })))
    renderApp('/admin/bookings')
    await screen.findByRole('table')
    await userEvent.click(cancelButton(rows()[0])!)
    const confirm = await screen.findByRole('button', { name: 'Yes, cancel booking' })
    await userEvent.click(confirm)
    const dialog = screen.getByRole('alertdialog')
    expect(await within(dialog).findByText('This page is only available to administrators.')).toBeInTheDocument()
    status = 500
    await userEvent.click(within(dialog).getByRole('button', { name: 'Yes, cancel booking' }))
    expect(await within(dialog).findByText('Something went wrong. Please try again.')).toBeInTheDocument()
    expect(screen.getByRole('alertdialog')).toBeInTheDocument()
  })
})
