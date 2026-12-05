import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { seedBooking } from '../mocks/bookingStore'
import { server } from '../mocks/server'
import { API, renderApp, setNow, signIn } from '../test/utils'

beforeEach(() => {
  setNow()
  signIn()
})

describe('BookingDetailPage', () => {
  it('shows the booking without the actual-use section while no receipt arrived', async () => {
    const id = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:30:00+01:00' })
    renderApp(`/bookings/${id}`)
    expect(await screen.findByRole('heading', { name: 'Cargo Bike 1' })).toBeInTheDocument()
    expect(screen.getByText(`Booking #${id}`)).toBeInTheDocument()
    expect(screen.getByText('Booked')).toBeInTheDocument()
    expect(screen.getByText('Tue, 17 Nov 2026')).toBeInTheDocument()
    expect(screen.getByText('10:00–11:30')).toBeInTheDocument()
    expect(screen.getByText('CHF 7.50')).toBeInTheDocument()
    expect(screen.queryByText('Actual use')).not.toBeInTheDocument()
    expect(within(screen.getByRole('main')).getByRole('link', { name: 'My bookings' })).toBeInTheDocument()
  })

  it('shows actualStart, actualEnd and endReason when present', async () => {
    const id = seedBooking({
      resourceId: 2, start: '2026-11-10T14:00:00+01:00', end: '2026-11-10T15:00:00+01:00', status: 'COMPLETED',
      actualStart: '2026-11-10T14:02:00+01:00', actualEnd: '2026-11-10T14:55:00+01:00', endReason: 'CHECK_OUT',
    })
    renderApp(`/bookings/${id}`)
    const list = await screen.findByLabelText('Actual use')
    expect(list).toHaveTextContent('Checked inTue, 10 Nov 2026, 14:02')
    expect(list).toHaveTextContent('EndedTue, 10 Nov 2026, 14:55')
    expect(list).toHaveTextContent('End reasonChecked out at the terminal')
  })

  it.each([
    ['AUTO_END', 'Ended automatically by the terminal'],
    ['MISSING_CHECKOUT', 'No check-out: ended at the booked end time'],
  ] as const)('labels end reason %s', async (endReason, label) => {
    const id = seedBooking({
      resourceId: 1, start: '2026-11-10T09:00:00+01:00', end: '2026-11-10T10:00:00+01:00', status: 'COMPLETED',
      actualStart: '2026-11-10T09:01:00+01:00', actualEnd: '2026-11-10T10:00:00+01:00', endReason,
    })
    renderApp(`/bookings/${id}`)
    expect(await screen.findByLabelText('Actual use')).toHaveTextContent(label)
  })

  it('shows only the check-in while the booking is in use', async () => {
    const id = seedBooking({
      resourceId: 1, start: '2026-11-16T09:30:00+01:00', end: '2026-11-16T11:00:00+01:00', status: 'CHECKED_IN',
      actualStart: '2026-11-16T09:28:00+01:00',
    })
    renderApp(`/bookings/${id}`)
    const list = await screen.findByLabelText('Actual use')
    expect(list).toHaveTextContent('Checked inMon, 16 Nov 2026, 09:28')
    expect(list).not.toHaveTextContent('Ended')
    expect(list).not.toHaveTextContent('End reason')
  })

  it('shows NOT_FOUND for a booking that is not the caller\'s', async () => {
    renderApp('/bookings/999')
    expect(await screen.findByRole('alert')).toHaveTextContent('This resource or booking is not available.')
    expect(within(screen.getByRole('main')).getByRole('link', { name: 'My bookings' })).toHaveAttribute('href', '/bookings')
  })

  it('tolerates a backend without the new fields', async () => {
    server.use(http.get(`${API}/bookings/:id`, () => HttpResponse.json({
      id: 5, resource: { id: 1, name: 'Cargo Bike 1', type: 'MOBILE', position: null },
      start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00', status: 'BOOKED',
      price: '5.00', currency: 'CHF', cancellable: true, createdAt: '2026-11-16T09:00:00+01:00',
    })))
    renderApp('/bookings/5')
    expect(await screen.findByRole('heading', { name: 'Cargo Bike 1' })).toBeInTheDocument()
    expect(screen.queryByLabelText('Actual use')).not.toBeInTheDocument()
  })

  it('is reached from the bookings list', async () => {
    const id = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:30:00+01:00' })
    renderApp('/bookings')
    const table = await screen.findByRole('table')
    await userEvent.click(within(table).getByRole('link', { name: `Details of booking #${id}` }))
    expect(await screen.findByText(`Booking #${id}`)).toBeInTheDocument()
    const crumbs = screen.getByRole('navigation', { name: 'breadcrumb' })
    expect(within(crumbs).getByRole('link', { name: 'My bookings' })).toHaveAttribute('href', '/bookings')
    expect(within(crumbs).getByText('Booking details')).toHaveAttribute('aria-current', 'page')
  })
})
