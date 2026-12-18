import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { beforeEach, describe, expect, it } from 'vitest'
import { addForeignBooking } from '../mocks/bookingStore'
import { contractAvailability, resourceDetails } from '../mocks/fixtures'
import { server } from '../mocks/server'
import { API, renderApp, setNow, signIn } from '../test/utils'

beforeEach(() => {
  signIn()
  setNow() // Monday 2026-11-16 in Zurich
})

function recordAvailability() {
  const ranges: string[] = []
  server.use(http.get(`${API}/resources/:id/availability`, ({ request, params }) => {
    const u = new URL(request.url)
    ranges.push(`${u.searchParams.get('from')}..${u.searchParams.get('to')}`)
    return HttpResponse.json({
      resourceId: Number(params.id), timeZone: 'Europe/Zurich', slotMinutes: 30, maxDurationMinutes: 240, horizonDays: 30,
      from: u.searchParams.get('from'), to: u.searchParams.get('to'), days: [],
    })
  }))
  return ranges
}

describe('ResourceDetailsPage', () => {
  it('shows details and the bookable hours folded into one line', async () => {
    renderApp('/resources/2')

    expect(await screen.findByRole('heading', { name: 'Project Room D2.14' })).toBeInTheDocument()
    expect(screen.getByText('Building D, Room 2.14')).toBeInTheDocument()
    expect(screen.getByText('CHF 0.00 / h')).toBeInTheDocument()
    expect(screen.getByText('Europe/Zurich')).toBeInTheDocument()
    expect(screen.getByText('Mon-Fri 07:00-21:00 · Sat 09:00-14:00')).toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Resource information' })).toHaveTextContent('Fixed')
    expect(screen.queryByText(/Sun/)).not.toBeInTheDocument()
  })

  it('renders the contract example for resource 3', async () => {
    // The example date is a Tuesday: go there by pointing "today" into that week.
    setNow('2026-11-17T07:00:00+01:00')
    server.use(http.get(`${API}/resources/3/availability`, () =>
      HttpResponse.json({ ...contractAvailability, from: '2026-11-16', to: '2026-11-22' }),
    ))
    renderApp('/resources/3')

    const day = await screen.findByRole('region', { name: '2026-11-17' })
    const items = within(day).getAllByRole('listitem')
    expect(items.map((i) => i.textContent)).toEqual([
      '08:00–08:30Past', '08:30–09:00Booked', '09:00–09:30Available',
    ])
  })

  it('requests Monday to Sunday and navigates between weeks', async () => {
    const ranges = recordAvailability()
    renderApp('/resources/1')
    await screen.findByRole('heading', { name: 'Cargo Bike 1' })

    const prev = screen.getByRole('button', { name: /Previous week/ })
    const next = screen.getByRole('button', { name: /Next week/ })
    await waitFor(() => expect(ranges).toEqual(['2026-11-16..2026-11-22']))
    expect(screen.getByText('16 Nov – 22 Nov')).toBeInTheDocument()
    expect(prev).toBeDisabled()

    await waitFor(() => expect(next).toBeEnabled())
    await userEvent.click(next)
    await waitFor(() => expect(ranges).toEqual(['2026-11-16..2026-11-22', '2026-11-23..2026-11-29']))
    expect(prev).toBeEnabled()

    await userEvent.click(prev)
    await waitFor(() => expect(ranges.at(-1)).toBe('2026-11-16..2026-11-22'))
    expect(prev).toBeDisabled()
  })

  it('stops at the last week that starts within the 30-day horizon', async () => {
    // Now is Monday 2026-11-16: horizon ends 2026-12-16, so the last useful week starts Monday 2026-12-14.
    const ranges = recordAvailability()
    renderApp('/resources/1')
    const next = await screen.findByRole('button', { name: /Next week/ })
    await waitFor(() => expect(next).toBeEnabled()) // the horizon comes with the first week's availability

    for (let i = 0; i < 4; i++) await userEvent.click(next)
    await waitFor(() => expect(ranges.at(-1)).toBe('2026-12-14..2026-12-20'))
    expect(next).toBeDisabled()
  })

  it('allows one more week when the horizon reaches into it', async () => {
    setNow('2026-11-21T10:00:00+01:00') // Saturday: horizon ends 2026-12-21, which is the Monday of one more week
    const ranges = recordAvailability()
    renderApp('/resources/1')
    const next = await screen.findByRole('button', { name: /Next week/ })
    await waitFor(() => expect(next).toBeEnabled())
    for (let i = 0; i < 5; i++) await userEvent.click(next)
    await waitFor(() => expect(ranges.at(-1)).toBe('2026-12-21..2026-12-27'))
    expect(next).toBeDisabled()
  })

  it('computes the current week in the resource time zone, not the browser zone', async () => {
    // Sunday 23:30 UTC is already Monday 00:30 in Zurich.
    setNow('2026-11-22T23:30:00Z')
    const ranges = recordAvailability()
    renderApp('/resources/1')
    await waitFor(() => expect(ranges).toEqual(['2026-11-23..2026-11-29']))
  })

  it('shows the not-available message for an unknown resource', async () => {
    renderApp('/resources/999')
    expect(await screen.findByRole('alert')).toHaveTextContent('This resource or booking is not available.')
  })

  it('shows an availability error with retry while keeping the details', async () => {
    let fail = true
    server.use(http.get(`${API}/resources/1/availability`, () =>
      fail
        ? HttpResponse.json({ code: 'NOT_FOUND', detail: 'gone' }, { status: 404 })
        : HttpResponse.json({ ...contractAvailability, resourceId: 1 }),
    ))
    renderApp('/resources/1')

    expect(await screen.findByRole('alert')).toHaveTextContent('This resource or booking is not available.')
    expect(screen.getByRole('heading', { name: resourceDetails[0].name })).toBeInTheDocument()
    fail = false
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument())
  })

  it('shows a loading state while the resource loads', () => {
    renderApp('/resources/1')
    expect(screen.getByRole('status')).toHaveTextContent('Loading resource')
  })
})

describe('Use now (walk-in)', () => {
  /** Records the walk-in requests; the default handlers still answer. */
  function recordWalkIn() {
    const calls = { options: 0, posts: [] as unknown[] }
    server.use(
      http.get(`${API}/resources/:id/walk-in`, () => { calls.options++ }),
      http.post(`${API}/resources/:id/walk-in`, async ({ request }) => { calls.posts.push(await request.clone().json()) }),
    )
    return calls
  }

  const durationLabels = (dialog: HTMLElement) =>
    within(dialog).getAllByRole('radio').map((r) => r.closest('label')!.textContent)

  it('starts a booking from now with the chosen duration and opens it', async () => {
    const calls = recordWalkIn()
    renderApp('/resources/1')
    const card = await screen.findByRole('region', { name: 'Free right now' })
    expect(card).toHaveTextContent('Available until 18:00')

    await userEvent.click(within(card).getByRole('button', { name: 'Use now' }))
    const dialog = await screen.findByRole('dialog', { name: 'Use Cargo Bike 1 now' })
    expect(dialog).toHaveTextContent('Starts at 10:00')
    expect(durationLabels(dialog)).toEqual(['30 minuntil 10:30', '60 minuntil 11:00', '90 minuntil 11:30', '120 minuntil 12:00'])
    expect(within(dialog).getByRole('radio', { name: /30 min/ })).toBeChecked()

    await userEvent.click(within(dialog).getByRole('radio', { name: /60 min/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Start now' }))

    expect(await screen.findByText(/Booking #1/)).toBeInTheDocument()
    expect(screen.getByText('10:00–11:00')).toBeInTheDocument()
    expect(calls.posts).toEqual([{ durationMinutes: 60 }])
    expect(await screen.findByText(/You can use Cargo Bike 1 until 11:00/)).toBeInTheDocument()
  })

  it('offers only durations that end before the next booking', async () => {
    addForeignBooking(1, '2026-11-16T11:00:00+01:00', '2026-11-16T12:00:00+01:00')
    renderApp('/resources/1')
    const card = await screen.findByRole('region', { name: 'Free right now' })
    expect(card).toHaveTextContent('Available until 11:00')
    await userEvent.click(within(card).getByRole('button', { name: 'Use now' }))
    expect(durationLabels(await screen.findByRole('dialog'))).toEqual(['30 minuntil 10:30', '60 minuntil 11:00'])
  })

  it('offers only durations that end before the end of the bookable window', async () => {
    setNow('2026-11-16T17:10:00+01:00')
    renderApp('/resources/1')
    const card = await screen.findByRole('region', { name: 'Free right now' })
    await userEvent.click(within(card).getByRole('button', { name: 'Use now' }))
    expect(durationLabels(await screen.findByRole('dialog'))).toEqual(['30 minuntil 17:40'])
  })

  it.each([
    ['the resource is in use right now', () => addForeignBooking(1, '2026-11-16T09:30:00+01:00', '2026-11-16T10:30:00+01:00')],
    ['the next booking starts in less than 30 minutes', () => addForeignBooking(1, '2026-11-16T10:15:00+01:00', '2026-11-16T11:00:00+01:00')],
    ['it is outside the bookable hours', () => setNow('2026-11-15T10:00:00+01:00')],
  ])('is hidden while %s', async (_, arrange) => {
    arrange()
    const calls = recordWalkIn()
    renderApp('/resources/1')
    await screen.findByRole('heading', { name: 'Cargo Bike 1' })
    await waitFor(() => expect(calls.options).toBeGreaterThan(0))
    await screen.findByRole('heading', { name: 'Book a time slot' })
    await waitFor(() => expect(screen.queryByRole('status')).not.toBeInTheDocument())
    await new Promise((resolve) => setTimeout(resolve, 50)) // let the walk-in options render
    expect(screen.queryByRole('button', { name: 'Use now' })).not.toBeInTheDocument()
  })

  it('explains a conflict and refreshes the options when someone was faster', async () => {
    renderApp('/resources/1')
    const card = await screen.findByRole('region', { name: 'Free right now' })
    await userEvent.click(within(card).getByRole('button', { name: 'Use now' }))
    const dialog = await screen.findByRole('dialog')
    addForeignBooking(1, '2026-11-16T10:00:00+01:00', '2026-11-16T10:30:00+01:00')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Start now' }))

    expect(await screen.findByText(/Someone else just started using or booked this resource/)).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Use now' })).not.toBeInTheDocument())
  })
})
