import type { AdminBooking, Booking, BookingEndReason, BookingStatus, Page } from '../services/types'
import { CHANGE_CUTOFF_MINUTES } from '../utils/booking'
import { priceFor } from '../utils/price'
import { addDays, todayIn } from '../utils/week'
import { mockUser, resourceDetails } from './fixtures'
import { toZoneIso, zoneOffset } from './time'

// In-memory bookings of the mock backend. Tests reset it after every test (src/test/setup.ts).
// The mock user (fixtures.ts) is the only "me"; bookings of `other` only block slots.

const BLOCKING: BookingStatus[] = ['BOOKED', 'CHECKED_IN']

interface StoredBooking {
  id: number
  resourceId: number
  startMs: number
  endMs: number
  status: BookingStatus
  owner: 'me' | 'other'
  createdMs: number
  /** Server refuses cancellation although the client was told it is cancellable. */
  locked: boolean
  /** From terminal receipts (ble-protocol.md §13.2). */
  actualStartMs: number | null
  actualEndMs: number | null
  endReason: BookingEndReason | null
}

let bookings: StoredBooking[] = []
let nextId = 1

export function resetBookings() {
  bookings = []
  nextId = 1
}

export const isBlocking = (b: { status: BookingStatus }) => BLOCKING.includes(b.status)

export function findOverlap(resourceId: number, startMs: number, endMs: number) {
  return bookings.find((b) => b.resourceId === resourceId && isBlocking(b) && b.startMs < endMs && b.endMs > startMs)
}

export function blockingBookings(resourceId: number) {
  return bookings.filter((b) => b.resourceId === resourceId && isBlocking(b))
}

export function createStored(
  resourceId: number, startMs: number, endMs: number,
  options: { status?: BookingStatus; owner?: 'me' | 'other' } = {},
): StoredBooking {
  const booking: StoredBooking = {
    id: nextId++, resourceId, startMs, endMs,
    status: options.status ?? 'BOOKED', owner: options.owner ?? 'me',
    createdMs: Date.now(), locked: false, actualStartMs: null, actualEndMs: null, endReason: null,
  }
  bookings.push(booking)
  return booking
}

export function getMine(id: number) {
  return bookings.find((b) => b.id === id && b.owner === 'me')
}

export function listMine(scope: 'upcoming' | 'past' | 'all'): StoredBooking[] {
  const now = Date.now()
  const mine = bookings.filter((b) => b.owner === 'me')
  const upcoming = mine.filter((b) => b.endMs > now && isBlocking(b)).sort((a, b) => a.startMs - b.startMs)
  const past = mine.filter((b) => !(b.endMs > now && isBlocking(b))).sort((a, b) => b.startMs - a.startMs)
  return scope === 'upcoming' ? upcoming : scope === 'past' ? past : [...upcoming, ...past]
}

export function toDto(b: StoredBooking): Booking {
  const resource = resourceDetails.find((r) => r.id === b.resourceId)!
  const minutes = (b.endMs - b.startMs) / 60_000
  return {
    id: b.id,
    resource: { id: resource.id, name: resource.name, type: resource.type, position: resource.position },
    start: toZoneIso(b.startMs, resource.timeZone),
    end: toZoneIso(b.endMs, resource.timeZone),
    status: b.status,
    price: priceFor(resource.pricePerHour, minutes),
    currency: 'CHF',
    // D12. `locked` is deliberately not part of this, see lockBooking().
    cancellable: isChangeable(b),
    createdAt: toZoneIso(b.createdMs, resource.timeZone),
    actualStart: b.actualStartMs === null ? null : toZoneIso(b.actualStartMs, resource.timeZone),
    actualEnd: b.actualEndMs === null ? null : toZoneIso(b.actualEndMs, resource.timeZone),
    endReason: b.endReason,
  }
}

/** The owners of the mock bookings: "me" is the signed-in mock user. */
const OWNERS = {
  me: { id: mockUser.id, username: mockUser.username, email: mockUser.email },
  other: { id: 99, username: 'other', email: 'other@example.com' },
}

export interface AdminBookingQuery {
  status?: string | null
  resourceId?: string | null
  from?: string | null
  to?: string | null
  page: number
  size: number
}

/** All users' bookings for GET /admin/bookings: overlapping [from, to), latest start first. */
export function listAll(q: AdminBookingQuery): Page<AdminBooking> {
  const from = q.from ? Date.parse(q.from) : -Infinity
  const to = q.to ? Date.parse(q.to) : Infinity
  const matching = bookings
    .filter((b) => (!q.status || b.status === q.status)
      && (!q.resourceId || String(b.resourceId) === q.resourceId)
      && b.endMs > from && b.startMs < to)
    .sort((a, b) => b.startMs - a.startMs || b.id - a.id)
  return {
    items: matching.slice(q.page * q.size, (q.page + 1) * q.size).map((b) => {
      const { cancellable: _cancellable, ...dto } = toDto(b)
      return { ...dto, owner: OWNERS[b.owner] }
    }),
    total: matching.length,
    page: q.page,
    size: q.size,
  }
}

/** D12 (#222, #225): BOOKED and now < start − 10 min. */
const isChangeable = (b: StoredBooking) => b.status === 'BOOKED' && Date.now() < b.startMs - CHANGE_CUTOFF_MINUTES * 60_000

/** Why a change (cancel, extend) is refused, in the backend's order: status first, then the window. */
export function changeRefusal(b: StoredBooking): 'INVALID_STATUS' | 'CHANGE_WINDOW_CLOSED' | null {
  if (b.status !== 'BOOKED' || b.locked) return 'INVALID_STATUS'
  return isChangeable(b) ? null : 'CHANGE_WINDOW_CLOSED'
}

export function cancelStored(b: StoredBooking): 'ok' | 'INVALID_STATUS' | 'CHANGE_WINDOW_CLOSED' {
  if (b.status === 'CANCELLED') return 'ok'
  const refusal = changeRefusal(b)
  if (refusal) return refusal
  b.status = 'CANCELLED'
  return 'ok'
}

/** Any user's booking by id, for the admin endpoints. */
export const getAny = (id: number) => bookings.find((b) => b.id === id)

/** Same as findOverlap, ignoring one booking (an extension must not collide with itself). */
export function findOverlapExcept(id: number, resourceId: number, startMs: number, endMs: number) {
  return bookings.find((b) => b.id !== id && b.resourceId === resourceId && isBlocking(b) && b.startMs < endMs && b.endMs > startMs)
}

export function extendStored(b: StoredBooking, endMs: number) {
  b.endMs = endMs
}

/**
 * Resource set INACTIVE (FR-03.02): BOOKED bookings that can still be changed (start > now + 10 min) are cancelled,
 * the rest stays, also bookings whose check-in window has opened. Returns how many.
 */
export function cancelFutureBooked(resourceId: number, nowMs = Date.now()): number {
  const future = bookings.filter((b) => b.resourceId === resourceId && b.status === 'BOOKED'
    && b.startMs > nowMs + CHANGE_CUTOFF_MINUTES * 60_000)
  future.forEach((b) => { b.status = 'CANCELLED' })
  return future.length
}

// ---- Test and dev helpers -------------------------------------------------------------------

interface SeedOptions {
  resourceId: number
  /** ISO-8601 with offset, e.g. 2026-11-18T09:00:00+01:00 */
  start: string
  end: string
  status?: BookingStatus
  /** ISO-8601, as set by a terminal receipt. */
  actualStart?: string
  actualEnd?: string
  endReason?: BookingEndReason
}

/** Adds a booking of the mock user (or of `other`). Returns its id. */
export function seedBooking(
  { resourceId, start, end, status, actualStart, actualEnd, endReason, owner }: SeedOptions & { owner?: 'me' | 'other' },
): number {
  const stored = createStored(resourceId, Date.parse(start), Date.parse(end), { status, owner })
  stored.actualStartMs = actualStart ? Date.parse(actualStart) : null
  stored.actualEndMs = actualEnd ? Date.parse(actualEnd) : null
  stored.endReason = endReason ?? null
  return stored.id
}

/** Adds a booking of someone else. Seed it after a page loaded to provoke 409 BOOKING_OVERLAP. */
export function addForeignBooking(resourceId: number, start: string, end: string): void {
  createStored(resourceId, Date.parse(start), Date.parse(end), { owner: 'other' })
}

/**
 * From now on DELETE answers 409 INVALID_STATUS for this booking, while GET still reports
 * `cancellable: true`. This is the "check-in happened after the list was loaded" case.
 */
export function lockBooking(id: number): void {
  const b = bookings.find((x) => x.id === id)
  if (b) b.locked = true
}

/** A few bookings for `VITE_USE_MOCKS=true npm run dev`. */
export function seedDemoBookings(now = new Date()): void {
  const zone = 'Europe/Zurich'
  const isWeekend = (d: string) => [0, 6].includes(new Date(`${d}T00:00:00Z`).getUTCDay())
  const weekday = (from: string, step: number) => {
    let d = from
    while (isWeekend(d)) d = addDays(d, step)
    return d
  }
  const iso = (date: string, time: string) => `${date}T${time}:00${zoneOffset(date, zone)}`
  const today = todayIn(zone, now)
  const next = weekday(addDays(today, 1), 1)
  const last = weekday(addDays(today, -2), -1)
  seedBooking({ resourceId: 2, start: iso(next, '10:00'), end: iso(next, '11:30') })
  seedBooking({
    resourceId: 1, start: iso(last, '09:00'), end: iso(last, '10:00'), status: 'COMPLETED',
    actualStart: iso(last, '09:03'), actualEnd: iso(last, '09:52'), endReason: 'CHECK_OUT',
  })
  addForeignBooking(2, iso(next, '14:00'), iso(next, '16:00'))
}
