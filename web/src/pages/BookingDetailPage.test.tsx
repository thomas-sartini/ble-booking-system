import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { addForeignBooking, seedBooking } from '../mocks/bookingStore'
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

describe('BookingDetailPage extend', () => {
  it('shows Extend booking only while the booking is changeable (BOOKED, now < start − 10 min)', async () => {
    const open = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00' })
    const cutoff = seedBooking({ resourceId: 1, start: '2026-11-16T10:10:00+01:00', end: '2026-11-16T11:00:00+01:00' })
    const checkedIn = seedBooking({
      resourceId: 1, start: '2026-11-18T10:00:00+01:00', end: '2026-11-18T11:00:00+01:00', status: 'CHECKED_IN',
    })
    const { unmount } = renderApp(`/bookings/${open}`)
    expect(await screen.findByRole('button', { name: 'Extend booking' })).toBeInTheDocument()
    unmount()
    for (const id of [cutoff, checkedIn]) {
      const view = renderApp(`/bookings/${id}`)
      await screen.findByRole('heading', { name: 'Cargo Bike 1' })
      expect(screen.queryByRole('button', { name: 'Extend booking' })).not.toBeInTheDocument()
      view.unmount()
    }
  })

  it('extends and shows the new end and price from the backend', async () => {
    const id = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00' })
    renderApp(`/bookings/${id}`)
    await userEvent.click(await screen.findByRole('button', { name: 'Extend booking' }))
    const dialog = await screen.findByRole('dialog')
    expect(dialog).toHaveTextContent('Start10:00')
    expect(dialog).toHaveTextContent('Current end11:00')
    await userEvent.selectOptions(await within(dialog).findByLabelText('New end'), '12:00 (2 h in total)')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Extend booking' }))

    expect(await screen.findByText('Booking extended until 12:00.')).toBeInTheDocument()
    expect(await screen.findByText('10:00–12:00')).toBeInTheDocument()
    expect(screen.getByText('CHF 10.00')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('explains a stale page (CHANGE_WINDOW_CLOSED), closes the dialog and reloads the booking', async () => {
    const id = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00' })
    let loads = 0
    server.use(
      http.get(`${API}/bookings/${id}`, () => { loads += 1; return undefined }),
      http.patch(`${API}/bookings/${id}`, () => HttpResponse.json({ code: 'CHANGE_WINDOW_CLOSED' }, { status: 409 })),
    )
    renderApp(`/bookings/${id}`)
    await userEvent.click(await screen.findByRole('button', { name: 'Extend booking' }))
    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByLabelText('New end')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Extend booking' }))

    expect(await screen.findByRole('alert')).toHaveTextContent(
      'The check-in window has opened, the booking can no longer be changed.')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => expect(loads).toBe(2))
  })

  it('keeps the dialog on BOOKING_OVERLAP and reloads the booking when the dialog is closed', async () => {
    const id = seedBooking({ resourceId: 1, start: '2026-11-17T10:00:00+01:00', end: '2026-11-17T11:00:00+01:00' })
    let loads = 0
    server.use(http.get(`${API}/bookings/${id}`, () => { loads += 1; return undefined }))
    renderApp(`/bookings/${id}`)
    await userEvent.click(await screen.findByRole('button', { name: 'Extend booking' }))
    const dialog = await screen.findByRole('dialog')
    await within(dialog).findByLabelText('New end')
    addForeignBooking(1, '2026-11-17T11:00:00+01:00', '2026-11-17T12:00:00+01:00')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Extend booking' }))

    expect(await within(dialog).findByText('Someone just booked this time. Please choose another slot.')).toBeInTheDocument()
    await userEvent.click(within(dialog).getByRole('button', { name: 'Keep as is' }))
    await waitFor(() => expect(loads).toBe(2))
  })
})
