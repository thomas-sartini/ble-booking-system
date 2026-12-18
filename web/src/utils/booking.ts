import type { Booking, BookingEndReason, DayAvailability, DayName, Invoice, Slot, WeeklyWindow } from '../services/types'
import { isoTime } from './week'

/**
 * The backend's default maximum booking duration (`app.booking.max-duration`). The screens use the value the
 * availability response carries (`maxDurationMinutes`); this default is only for the mocks and tests.
 */
export const MAX_DURATION_MINUTES = 4 * 60

/**
 * The backend's default booking horizon (`app.booking.horizon`). The screens use `horizonDays` from the
 * availability response; this default is only for the mocks and tests.
 */
export const BOOKING_HORIZON_DAYS = 30

/**
 * A booking can be extended or cancelled while it is BOOKED and now < start − 10 min, i.e. before the check-in window
 * opens (docs/specs/api/rest-api.md). The server decides; the UI only uses this to hide actions that cannot work.
 */
export const CHANGE_CUTOFF_MINUTES = 10

/** The client-side hint for the change cut-off, for bookings that carry no `cancellable` flag (admin list). */
export function isChangeable(b: { status: string; start: string }, now: number = Date.now()): boolean {
  return b.status === 'BOOKED' && now < Date.parse(b.start) - CHANGE_CUTOFF_MINUTES * 60_000
}

export const maxDurationMessage = (minutes: number) => `A booking can last at most ${formatDuration(minutes)}.`
export const MAX_DURATION_MESSAGE = maxDurationMessage(MAX_DURATION_MINUTES)
export const NOT_AVAILABLE_MESSAGE = 'The selection must only contain available, consecutive slots.'
export const ONE_WINDOW_MESSAGE = 'A booking must stay within one bookable time window. Choose a shorter range.'

const DAY_BY_INDEX: DayName[] = ['SUNDAY', 'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY']
const minutesOf = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5))

/**
 * Whether start..end lies in one of the given windows, the same check as the backend (docs/specs/api/rest-api.md): a
 * window
 * on the start's weekday that contains the start and does not end before the end. Adjacent windows are not joined, so
 * 11:00–13:00 is rejected for the windows 08:00–12:00 and 12:00–18:00. Start and end are ISO texts in the resource's
 * zone.
 */
export function inOneWindow(windows: WeeklyWindow[], start: string, end: string): boolean {
  const day = DAY_BY_INDEX[new Date(`${start.slice(0, 10)}T00:00:00Z`).getUTCDay()]
  const from = minutesOf(isoTime(start))
  const to = minutesOf(isoTime(end))
  return start.slice(0, 10) === end.slice(0, 10) && windows.some((w) =>
    w.dayOfWeek === day && minutesOf(w.start) <= from && from < minutesOf(w.end) && to <= minutesOf(w.end))
}

/** A contiguous range of slots on one day. `anchor` is the first click; `complete` after the second click. */
export interface Selection {
  date: string
  anchor: number
  from: number
  to: number
  complete: boolean
}

export type PickResult = { selection: Selection } | { selection: Selection | null; error: string }

/**
 * Applies a click on slot `index` of `day`.
 * 1st click: selects that slot. Each further click on the same day outside the selection extends the range up to
 * it; a click inside a completed range starts a new selection there, as does a click on another day.
 * A range is rejected (previous selection kept) if it crosses a slot that is not AVAILABLE or
 * not directly adjacent, leaves the bookable window of its start, or exceeds the maximum duration.
 */
export function pickSlot(
  prev: Selection | null,
  day: DayAvailability,
  index: number,
  slotMinutes: number,
  /** The resource's eligible windows; without them the window check is skipped. */
  windows?: WeeklyWindow[],
  maxMinutes: number = MAX_DURATION_MINUTES,
): PickResult {
  const clicked = day.slots[index]
  if (!clicked || clicked.status !== 'AVAILABLE') {
    return { selection: prev, error: NOT_AVAILABLE_MESSAGE }
  }
  const inside = !!prev && prev.complete && index >= prev.from && index <= prev.to
  if (!prev || prev.date !== day.date || inside) {
    return { selection: { date: day.date, anchor: index, from: index, to: index, complete: false } }
  }
  const from = Math.min(prev.from, index)
  const to = Math.max(prev.to, index)
  const range = day.slots.slice(from, to + 1)
  const consecutive = range.every(
    (s, i) => s.status === 'AVAILABLE' && (i === 0 || range[i - 1].end === s.start),
  )
  if (!consecutive) return { selection: prev, error: NOT_AVAILABLE_MESSAGE }
  if (windows && !inOneWindow(windows, range[0].start, range[range.length - 1].end)) {
    return { selection: prev, error: ONE_WINDOW_MESSAGE }
  }
  if (range.length * slotMinutes > maxMinutes) return { selection: prev, error: maxDurationMessage(maxMinutes) }
  return { selection: { date: day.date, anchor: prev.anchor, from, to, complete: true } }
}

export function selectedSlots(day: DayAvailability | undefined, selection: Selection | null): Slot[] {
  return day && selection ? day.slots.slice(selection.from, selection.to + 1) : []
}

/** "1 h 30 min", "2 h", "30 min" */
export function formatDuration(minutes: number): string {
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return [h ? `${h} h` : '', m ? `${m} min` : ''].filter(Boolean).join(' ')
}

/**
 * The new ends a booking can be extended to: the end of every AVAILABLE slot that follows the current end without a
 * gap, as long as the whole booking stays within the maximum duration. These are the slot-grid ends of the resource's
 * windows, so it is the same grid as when booking. With `windows`, the booking must also stay in one window
 * ({@link inOneWindow}). Ends are ISO strings, earliest first.
 */
export function extensionEnds(
  day: DayAvailability | undefined, start: string, currentEnd: string, windows?: WeeklyWindow[],
  maxMinutes: number = MAX_DURATION_MINUTES,
): string[] {
  if (!day) return []
  const startMs = Date.parse(start)
  const ends: string[] = []
  let cursor = currentEnd
  for (const slot of day.slots) {
    if (slot.start !== cursor) continue
    if (slot.status !== 'AVAILABLE') break
    if ((Date.parse(slot.end) - startMs) / 60_000 > maxMinutes) break
    if (windows && !inOneWindow(windows, start, slot.end)) break
    ends.push(slot.end)
    cursor = slot.end
  }
  return ends
}

export const END_REASON_LABEL: Record<BookingEndReason, string> = {
  CHECK_OUT: 'Checked out at the terminal',
  AUTO_END: 'Ended automatically by the terminal',
  MISSING_CHECKOUT: 'No check-out: ended at the booked end time',
}

/** What a booking costs, shown the same way on every screen. */
export interface PriceView {
  /** Decimal string, null if nothing is billed. */
  amount: string | null
  label: 'Invoiced' | 'Booked price' | 'Not billed'
  invoiceId?: number
}

/**
 * Once invoiced, the invoice total counts: it bills the actual use, so it can differ from the booked price
 * (no-show 50 %, overtime, missing check-out fee). A cancelled booking is not billed. Otherwise the booked price.
 */
export function priceView(booking: Pick<Booking, 'status' | 'price'>, invoice?: Pick<Invoice, 'id' | 'finalPrice'>): PriceView {
  if (invoice) return { amount: invoice.finalPrice, label: 'Invoiced', invoiceId: invoice.id }
  if (booking.status === 'CANCELLED') return { amount: null, label: 'Not billed' }
  return { amount: booking.price, label: 'Booked price' }
}
