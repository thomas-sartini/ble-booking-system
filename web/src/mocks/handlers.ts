import { http, HttpResponse } from 'msw'
import type {
  AccountStatus, BookingScope, DayAvailability, DayName, Invoice, InvoiceStatus, ResourceRequest,
  Role, Slot, SlotStatus, UpdateUserRequest,
} from '../services/types'
import { contractAvailability, loginResponse, resourceDetails, resourceSummaries } from './fixtures'
import { BOOKING_HORIZON_DAYS, MAX_DURATION_MINUTES } from '../utils/booking'
import { addDays } from '../utils/week'
import {
  blockingBookings, cancelStored, changeRefusal, createStored, extendStored, findOverlap, findOverlapExcept, getAny,
  getMine, listAll, listMine, toDto,
} from './bookingStore'
import {
  acceptInvitation, createInvitation, createInvitations, findInvitation, listInvitations, listUsers, revokeInvitation, updateUser,
  useResetToken,
} from './accountStore'
import { listAudit } from './auditStore'
import {
  createAdminResource, getAdminResource, listAdminResources, setAdminResourceStatus, updateAdminResource,
  validateRequest,
} from './adminResourceStore'
import { toZoneIso, zoneOffset } from './time'
import {
  isPublicKeyShape, listDevices, listOpenConflicts, listTerminals, registerTerminal, resolveConflict, revokeDevice,
  setTerminalStatus,
} from './bleStore'

const BASE = import.meta.env.VITE_API_URL || 'http://localhost:8080'
const SLOT_MINUTES = 30
const MAX_RANGE_DAYS = 14

export function problem(status: number, code: string, detail: string, instance: string) {
  return HttpResponse.json(
    { type: 'about:blank', title: String(status), status, detail, instance, code },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  )
}

const unauthorized = (instance: string) => problem(401, 'UNAUTHORIZED', 'Authentication required.', instance)

const TERMINAL_STATUSES = ['ACTIVE', 'INACTIVE', 'REMOVED']

const DAY_NAMES: DayName[] = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']

function minutesToTime(total: number): string {
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

function toMinutes(time: string): number {
  const [h, m] = time.split(':').map(Number)
  return h * 60 + m
}

function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000)
}

function buildDays(resourceId: number, from: string, to: string): DayAvailability[] {
  const resource = resourceDetails.find((r) => r.id === resourceId)!
  const now = Date.now()
  const horizon = now + BOOKING_HORIZON_DAYS * 86_400_000
  const blocking = blockingBookings(resourceId)
  const days: DayAvailability[] = []
  for (let date = from; date <= to; date = addDays(date, 1)) {
    const dayName = DAY_NAMES[(new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7]
    const offset = zoneOffset(date, resource.timeZone)
    const slots: Slot[] = []
    for (const w of resource.windows.filter((w) => w.dayOfWeek === dayName)) {
      for (let m = toMinutes(w.start); m + SLOT_MINUTES <= toMinutes(w.end); m += SLOT_MINUTES) {
        const start = `${date}T${minutesToTime(m)}:00${offset}`
        const end = `${date}T${minutesToTime(m + SLOT_MINUTES)}:00${offset}`
        const startMs = Date.parse(start)
        if (startMs > horizon) continue
        const endMs = startMs + SLOT_MINUTES * 60_000
        let status: SlotStatus = 'AVAILABLE'
        if (startMs <= now) status = 'PAST'
        else {
          const blocker = blocking.find((b) => b.startMs < endMs && b.endMs > startMs)
          if (blocker) status = blocker.owner === 'me' ? 'BOOKED_BY_ME' : 'BOOKED'
        }
        slots.push({ start, end, status })
      }
    }
    days.push({ date, slots })
  }
  return days
}

/** Both ends inside one window of the resource on one day (D7). */
function inBookableWindow(resource: { timeZone: string; windows: { dayOfWeek: DayName; start: string; end: string }[] }, startMs: number, endMs: number): boolean {
  const startLocal = toZoneIso(startMs, resource.timeZone)
  const endLocal = toZoneIso(endMs, resource.timeZone)
  const sameDay = startLocal.slice(0, 10) === toZoneIso(endMs - 1, resource.timeZone).slice(0, 10)
  const dayName = DAY_NAMES[(new Date(`${startLocal.slice(0, 10)}T00:00:00Z`).getUTCDay() + 6) % 7]
  const startMin = toMinutes(startLocal.slice(11, 16))
  const endMin = toMinutes(endLocal.slice(11, 16))
  return sameDay && resource.windows.some(
    (w) => w.dayOfWeek === dayName && toMinutes(w.start) <= startMin && endMin <= toMinutes(w.end),
  )
}

/** 409 for a refused cancel or extension: wrong status, or BOOKED but the check-in window has opened. */
function changeRefused(code: 'INVALID_STATUS' | 'CHANGE_WINDOW_CLOSED', instance: string) {
  return problem(409, code, code === 'INVALID_STATUS'
    ? 'The booking can no longer be changed.'
    : 'The check-in window has opened.', instance)
}

const WALK_IN_DURATIONS = [30, 60, 90, 120]
const MAX_PAGE_SIZE = 100

const invoiceRecords: Invoice[] = [
  {
    id: 1, invoiceNumber: 'RE-2026-000001', bookingId: 12, userId: 2, finalPrice: '82.50', status: 'DUE',
    createdAt: '2026-11-01T10:00:00Z', dueDate: '2026-11-15', paidAt: null, qrReference: 'RF85RE2000000001',
    positions: [
      { kind: 'USAGE', label: 'Nutzung', quantityMinutes: 60, rate: '60.00', amount: '60.00' },
      { kind: 'OVERTIME', label: 'Überzeit (Faktor 1.5)', quantityMinutes: 15, rate: '90.00', amount: '22.50' },
    ],
    resourceName: 'Cargo Bike 1', bookedStart: '2026-10-01T08:00:00Z', bookedEnd: '2026-10-01T09:00:00Z',
    actualStart: '2026-10-01T08:00:00Z', actualEnd: '2026-10-01T09:15:00Z', endReason: 'CHECK_OUT',
    userName: 'Sam Staff', userEmail: 'staff@example.com',
  },
]

export function resetInvoiceRecords() {
  invoiceRecords[0].status = 'DUE'
}

export function setInvoiceRecordStatus(id: number, status: InvoiceStatus) {
  const invoice = invoiceRecords.find((item) => item.id === id)
  if (invoice) invoice.status = status
  return invoice
}

function pageInvoices(items: Invoice[], page: number, size: number) {
  return { items: items.slice(page * size, (page + 1) * size), total: items.length, page, size }
}

/** The walk-in start (now, rounded down to the minute) and the end of the window containing it, if any. */
function walkInWindow(resourceId: number) {
  const resource = resourceDetails.find((r) => r.id === resourceId)!
  const startMs = Math.floor(Date.now() / 60_000) * 60_000
  const local = toZoneIso(startMs, resource.timeZone)
  const date = local.slice(0, 10)
  const minute = toMinutes(local.slice(11, 16))
  const dayName = DAY_NAMES[(new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7]
  const ends = resource.windows
    .filter((w) => w.dayOfWeek === dayName && toMinutes(w.start) <= minute && minute < toMinutes(w.end))
    .map((w) => Date.parse(`${date}T${w.end}:00${zoneOffset(date, resource.timeZone)}`))
  return { resource, startMs, windowEndMs: ends.length ? Math.max(...ends) : null }
}

/** page/size of the admin lists, or a problem response. */
function paging(url: URL, instance: string) {
  const page = Number(url.searchParams.get('page') ?? 0)
  const size = Number(url.searchParams.get('size') ?? 20)
  if (!Number.isInteger(page) || page < 0) return problem(400, 'VALIDATION_ERROR', 'page must not be negative.', instance)
  if (!Number.isInteger(size) || size < 1 || size > MAX_PAGE_SIZE) {
    return problem(400, 'VALIDATION_ERROR', `size must be between 1 and ${MAX_PAGE_SIZE}.`, instance)
  }
  return { page, size }
}

export const handlers = [
  http.get(`${BASE}/invoices`, ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/invoices')
    return HttpResponse.json(invoiceRecords.filter((invoice) => invoice.userId === 2))
  }),

  http.get(`${BASE}/invoices/:id`, ({ request, params }) => {
    const instance = `/invoices/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const invoice = invoiceRecords.find((item) => item.id === Number(params.id))
    return invoice ? HttpResponse.json(invoice) : problem(404, 'NOT_FOUND', 'Invoice not found.', instance)
  }),

  http.get(`${BASE}/invoices/:id/pdf`, ({ request, params }) => {
    const instance = `/invoices/${params.id}/pdf`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    if (!request.headers.get('Accept')?.includes('application/pdf')) {
      return problem(406, 'NOT_ACCEPTABLE', 'Accept must include application/pdf.', instance)
    }
    return new HttpResponse(new Uint8Array([37, 80, 68, 70]), { headers: { 'Content-Type': 'application/pdf' } })
  }),

  http.get(`${BASE}/admin/invoices`, ({ request }) => {
    const instance = '/admin/invoices'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const url = new URL(request.url)
    const pagingResult = paging(url, instance)
    if (pagingResult instanceof Response) return pagingResult
    const status = url.searchParams.get('status') as InvoiceStatus | null
    const userId = url.searchParams.get('userId')
    const filtered = invoiceRecords.filter((invoice) =>
      (!status || invoice.status === status) && (!userId || invoice.userId === Number(userId)))
    return HttpResponse.json(pageInvoices(filtered, pagingResult.page, pagingResult.size))
  }),

  http.patch(`${BASE}/admin/invoices/:id`, async ({ request, params }) => {
    const instance = `/admin/invoices/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = await request.json().catch(() => null) as { status?: InvoiceStatus } | null
    if (!body?.status || !['DUE', 'PENDING', 'PAID'].includes(body.status)) {
      return problem(400, 'VALIDATION_ERROR', 'status must be DUE, PENDING or PAID.', instance)
    }
    const invoice = invoiceRecords.find((item) => item.id === Number(params.id))
    if (!invoice) return problem(404, 'NOT_FOUND', 'Invoice not found.', instance)
    invoice.status = body.status
    return HttpResponse.json(invoice)
  }),

  http.post(`${BASE}/auth/login`, async ({ request }) => {
    const body = (await request.json()) as { identifier?: string; password?: string }
    if (!body.identifier || !body.password) {
      return problem(400, 'VALIDATION_ERROR', 'identifier and password are required.', '/auth/login')
    }
    return HttpResponse.json(loginResponse)
  }),

  http.post(`${BASE}/auth/refresh`, () =>
    HttpResponse.json({
      accessToken: 'access-refreshed',
      tokenType: 'Bearer',
      expiresIn: 900,
      refreshToken: 'refresh-refreshed',
    }),
  ),

  http.post(`${BASE}/auth/logout`, () => new HttpResponse(null, { status: 204 })),

  http.get(`${BASE}/resources`, ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/resources')
    const url = new URL(request.url)
    const type = url.searchParams.get('type')
    const q = url.searchParams.get('q')?.toLowerCase()
    if (type && type !== 'MOBILE' && type !== 'FIXED') {
      return problem(400, 'VALIDATION_ERROR', 'type must be MOBILE or FIXED.', '/resources')
    }
    const result = resourceSummaries.filter(
      (r) =>
        (!type || r.type === type) &&
        (!q || [r.name, r.description, r.position].some((f) => f?.toLowerCase().includes(q))),
    )
    return HttpResponse.json(result)
  }),

  http.get(`${BASE}/resources/:id`, ({ request, params }) => {
    if (!request.headers.get('Authorization')) return unauthorized(`/resources/${params.id}`)
    const resource = resourceDetails.find((r) => String(r.id) === params.id)
    if (!resource) return problem(404, 'NOT_FOUND', 'Resource not found.', `/resources/${params.id}`)
    return HttpResponse.json(resource)
  }),

  http.get(`${BASE}/resources/:id/availability`, ({ request, params }) => {
    const instance = `/resources/${params.id}/availability`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const resource = resourceDetails.find((r) => String(r.id) === params.id)
    if (!resource) return problem(404, 'NOT_FOUND', 'Resource not found.', instance)

    const url = new URL(request.url)
    const from = url.searchParams.get('from')
    const to = url.searchParams.get('to')
    const isDate = (v: string | null): v is string => !!v && /^\d{4}-\d{2}-\d{2}$/.test(v) && !isNaN(Date.parse(v))
    if (!isDate(from) || !isDate(to)) {
      return problem(400, 'VALIDATION_ERROR', 'from and to are required (yyyy-MM-dd).', instance)
    }
    if (from > to) return problem(400, 'VALIDATION_ERROR', 'from must not be after to.', instance)
    if (daysBetween(from, to) + 1 > MAX_RANGE_DAYS) {
      return problem(400, 'VALIDATION_ERROR', `The range must not exceed ${MAX_RANGE_DAYS} days.`, instance)
    }

    if (resource.id === contractAvailability.resourceId && from === contractAvailability.from && to === contractAvailability.to) {
      return HttpResponse.json(contractAvailability)
    }
    return HttpResponse.json({
      resourceId: resource.id,
      timeZone: resource.timeZone,
      slotMinutes: SLOT_MINUTES,
      maxDurationMinutes: MAX_DURATION_MINUTES,
      horizonDays: BOOKING_HORIZON_DAYS,
      from,
      to,
      days: buildDays(resource.id, from, to),
    })
  }),

  http.post(`${BASE}/bookings`, async ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/bookings')
    const bad = (detail: string) => problem(400, 'VALIDATION_ERROR', detail, '/bookings')
    const body = (await request.json().catch(() => null)) as
      { resourceId?: unknown; start?: unknown; end?: unknown } | null
    const startMs = typeof body?.start === 'string' ? Date.parse(body.start) : NaN
    const endMs = typeof body?.end === 'string' ? Date.parse(body.end) : NaN
    if (typeof body?.resourceId !== 'number' || isNaN(startMs) || isNaN(endMs)) {
      return bad('resourceId, start and end are required.')
    }
    if (endMs <= startMs) return bad('end must be after start.')

    const resource = resourceDetails.find((r) => r.id === body.resourceId)
    const zone = resource?.timeZone ?? 'Europe/Zurich'
    const startLocal = toZoneIso(startMs, zone)
    const endLocal = toZoneIso(endMs, zone)
    const startMin = toMinutes(startLocal.slice(11, 16))
    const endMin = toMinutes(endLocal.slice(11, 16))
    const minutes = (endMs - startMs) / 60_000
    if (startLocal.slice(17, 19) !== '00' || startMin % SLOT_MINUTES !== 0 || endMin % SLOT_MINUTES !== 0) {
      return bad('start and end must lie on the slot grid.')
    }
    if (minutes > MAX_DURATION_MINUTES) return bad('The booking is too long.')
    const now = Date.now()
    if (startMs <= now) return bad('start must be in the future.')
    if (startMs > now + BOOKING_HORIZON_DAYS * 86_400_000) return bad('start is beyond the booking horizon.')

    if (!resource) return problem(404, 'NOT_FOUND', 'Resource not found.', '/bookings')
    if (!inBookableWindow(resource, startMs, endMs)) {
      return problem(409, 'OUTSIDE_AVAILABILITY', 'The interval is not inside a bookable window.', '/bookings')
    }
    if (findOverlap(resource.id, startMs, endMs)) {
      return problem(409, 'BOOKING_OVERLAP', 'The resource is already booked at this time.', '/bookings')
    }

    const stored = createStored(resource.id, startMs, endMs)
    return HttpResponse.json(toDto(stored), { status: 201, headers: { Location: `/bookings/${stored.id}` } })
  }),

  http.get(`${BASE}/bookings`, ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/bookings')
    const scope = new URL(request.url).searchParams.get('scope') ?? 'all'
    if (scope !== 'upcoming' && scope !== 'past' && scope !== 'all') {
      return problem(400, 'VALIDATION_ERROR', 'scope must be upcoming, past or all.', '/bookings')
    }
    return HttpResponse.json(listMine(scope as BookingScope).map(toDto))
  }),

  http.get(`${BASE}/bookings/:id`, ({ request, params }) => {
    const instance = `/bookings/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const booking = getMine(Number(params.id))
    if (!booking) return problem(404, 'NOT_FOUND', 'Booking not found.', instance)
    return HttpResponse.json(toDto(booking))
  }),

  http.delete(`${BASE}/bookings/:id`, ({ request, params }) => {
    const instance = `/bookings/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const booking = getMine(Number(params.id))
    if (!booking) return problem(404, 'NOT_FOUND', 'Booking not found.', instance)
    const refused = cancelStored(booking)
    if (refused !== 'ok') return changeRefused(refused, instance)
    return new HttpResponse(null, { status: 204 })
  }),

  // #222: only a later end; start and id stay. Checks in the backend's order, window and overlap like POST.
  http.patch(`${BASE}/bookings/:id`, async ({ request, params }) => {
    const instance = `/bookings/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { end?: unknown } | null
    const endMs = typeof body?.end === 'string' ? Date.parse(body.end) : NaN
    if (isNaN(endMs)) return problem(400, 'VALIDATION_ERROR', 'end is required.', instance)
    const booking = getMine(Number(params.id))
    if (!booking) return problem(404, 'NOT_FOUND', 'Booking not found.', instance)
    const refused = changeRefusal(booking)
    if (refused) return changeRefused(refused, instance)
    const bad = (detail: string) => problem(400, 'VALIDATION_ERROR', detail, instance)
    if (endMs <= booking.endMs) return bad('The new end must be after the current end.')

    const resource = resourceDetails.find((r) => r.id === booking.resourceId)!
    const zone = resource.timeZone
    const endMin = toMinutes(toZoneIso(endMs, zone).slice(11, 16))
    if (endMin % SLOT_MINUTES !== 0 || toZoneIso(endMs, zone).slice(17, 19) !== '00') {
      return bad('start and end must lie on the slot grid.')
    }
    if ((endMs - booking.startMs) / 60_000 > MAX_DURATION_MINUTES) return bad('The booking is too long.')
    if (!inBookableWindow(resource, booking.startMs, endMs)) {
      return problem(409, 'OUTSIDE_AVAILABILITY', 'The interval is not inside a bookable window.', instance)
    }
    if (findOverlapExcept(booking.id, booking.resourceId, booking.startMs, endMs)) {
      return problem(409, 'BOOKING_OVERLAP', 'The resource is already booked at this time.', instance)
    }
    extendStored(booking, endMs)
    return HttpResponse.json(toDto(booking))
  }),

  // #225: ADMIN only (the mock does not check the role); any owner, same rules as the owner's cancel.
  http.post(`${BASE}/admin/bookings/:id/cancel`, ({ request, params }) => {
    const instance = `/admin/bookings/${params.id}/cancel`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const booking = getAny(Number(params.id))
    if (!booking) return problem(404, 'NOT_FOUND', 'Booking not found.', instance)
    const refused = cancelStored(booking)
    if (refused !== 'ok') return changeRefused(refused, instance)
    return new HttpResponse(null, { status: 204 })
  }),

  // ---- ble-protocol.md §12.1 devices ----------------------------------------------------------

  http.get(`${BASE}/devices`, ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/devices')
    return HttpResponse.json(listDevices())
  }),

  http.delete(`${BASE}/devices/:id`, ({ request, params }) => {
    const instance = `/devices/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    if (revokeDevice(Number(params.id)) === 'not-found') return problem(404, 'NOT_FOUND', 'Device not found.', instance)
    return new HttpResponse(null, { status: 204 })
  }),

  // ---- §12.4 terminals and receipt conflicts (ADMIN; the mock does not check the role) ---------

  http.get(`${BASE}/admin/terminals`, ({ request }) => {
    if (!request.headers.get('Authorization')) return unauthorized('/admin/terminals')
    return HttpResponse.json(listTerminals())
  }),

  http.post(`${BASE}/admin/terminals`, async ({ request }) => {
    const instance = '/admin/terminals'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { resourceId?: unknown; publicKey?: unknown } | null
    if (typeof body?.resourceId !== 'number') return problem(400, 'VALIDATION_ERROR', 'resourceId is required.', instance)
    if (typeof body.publicKey !== 'string' || !isPublicKeyShape(body.publicKey)) {
      return problem(400, 'VALIDATION_ERROR', 'publicKey must be a P-256 public key (b64u, 87 chars).', instance)
    }
    const result = registerTerminal(body.resourceId, body.publicKey)
    if (!result.ok && result.code === 'NOT_FOUND') return problem(404, 'NOT_FOUND', 'Resource not found.', instance)
    if (!result.ok) {
      return problem(409, 'TERMINAL_EXISTS', 'The resource already has an ACTIVE or INACTIVE terminal.', instance)
    }
    return HttpResponse.json(result.bundle, { status: 201 })
  }),

  http.patch(`${BASE}/admin/terminals/:id`, async ({ request, params }) => {
    const instance = `/admin/terminals/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { status?: unknown } | null
    if (typeof body?.status !== 'string' || !TERMINAL_STATUSES.includes(body.status)) {
      return problem(400, 'VALIDATION_ERROR', 'status must be ACTIVE, INACTIVE or REMOVED.', instance)
    }
    const result = setTerminalStatus(Number(params.id), body.status as 'ACTIVE' | 'INACTIVE' | 'REMOVED')
    if (!result.ok && result.code === 'NOT_FOUND') return problem(404, 'NOT_FOUND', 'Terminal not found.', instance)
    if (!result.ok) return problem(400, 'VALIDATION_ERROR', 'A removed terminal cannot change its status.', instance)
    return HttpResponse.json(result.terminal)
  }),

  http.get(`${BASE}/admin/receipt-conflicts`, ({ request }) => {
    const instance = '/admin/receipt-conflicts'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const status = new URL(request.url).searchParams.get('status')
    if (status !== 'OPEN') return problem(400, 'VALIDATION_ERROR', 'status must be OPEN.', instance)
    return HttpResponse.json(listOpenConflicts())
  }),

  http.post(`${BASE}/admin/receipt-conflicts/:id/resolve`, async ({ request, params }) => {
    const instance = `/admin/receipt-conflicts/${params.id}/resolve`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { note?: unknown } | null
    const note = typeof body?.note === 'string' ? body.note.trim() : ''
    if (!note) return problem(400, 'VALIDATION_ERROR', 'note is required.', instance)
    if (note.length > 500) return problem(400, 'VALIDATION_ERROR', 'note must be at most 500 characters.', instance)
    const resolved = resolveConflict(String(params.id), note)
    if (!resolved) return problem(404, 'NOT_FOUND', 'Receipt conflict not found.', instance)
    return HttpResponse.json(resolved)
  }),

  // ---- FR-07.04 audit log and FR-04.05 all bookings (ADMIN; the mock does not check the role) ---

  http.get(`${BASE}/admin/audit-log`, ({ request }) => {
    const instance = '/admin/audit-log'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const url = new URL(request.url)
    const p = paging(url, instance)
    if (p instanceof Response) return p
    const q = (k: string) => url.searchParams.get(k)
    return HttpResponse.json(listAudit({
      action: q('action'), outcome: q('outcome'), actorId: q('actorId'), from: q('from'), to: q('to'), ...p,
    }))
  }),

  // ---- FR-01.01 invitations, FR-01.03 users, FR-01.05 password reset (the mock does not check the role) ----

  http.get(`${BASE}/admin/users`, ({ request }) => {
    const instance = '/admin/users'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const url = new URL(request.url)
    const p = paging(url, instance)
    if (p instanceof Response) return p
    const q = (k: string) => url.searchParams.get(k) ?? undefined
    return HttpResponse.json(listUsers({ role: q('role') as Role | undefined, status: q('status') as AccountStatus | undefined, q: q('q'), ...p }))
  }),

  http.patch(`${BASE}/admin/users/:id`, async ({ request, params }) => {
    const instance = `/admin/users/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const result = updateUser(Number(params.id), (await request.json()) as UpdateUserRequest)
    if ('error' in result) return problem(result.error.status, result.error.code, result.error.detail, instance)
    return HttpResponse.json(result.user)
  }),

  http.get(`${BASE}/admin/invitations`, ({ request }) => {
    const instance = '/admin/invitations'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const p = paging(new URL(request.url), instance)
    if (p instanceof Response) return p
    return HttpResponse.json(listInvitations(p.page, p.size))
  }),

  http.post(`${BASE}/admin/invitations`, async ({ request }) => {
    const instance = '/admin/invitations'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { email?: string; role?: Role } | null
    if (!body?.email || !body.role) return problem(400, 'VALIDATION_ERROR', 'email and role are required.', instance)
    const created = createInvitation(body.email, body.role)
    if (created === 'EXISTS') return problem(409, 'USER_EXISTS', 'A user with this email address already exists.', instance)
    return HttpResponse.json(created, { status: 201 })
  }),

  http.post(`${BASE}/admin/invitations/bulk`, async ({ request }) => {
    const instance = '/admin/invitations/bulk'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { invitations?: { email?: string; role?: string }[] } | null
    if (!body?.invitations || body.invitations.length < 1 || body.invitations.length > 200) {
      return problem(400, 'VALIDATION_ERROR', 'invitations must contain 1 to 200 rows.', instance)
    }
    return HttpResponse.json(createInvitations(body.invitations))
  }),

  http.delete(`${BASE}/admin/invitations/:id`, ({ request, params }) => {
    const instance = `/admin/invitations/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    return revokeInvitation(Number(params.id))
      ? new HttpResponse(null, { status: 204 })
      : problem(404, 'NOT_FOUND', 'Invitation not found.', instance)
  }),

  http.get(`${BASE}/invitations/:token`, ({ params }) => {
    const info = findInvitation(String(params.token))
    return info
      ? HttpResponse.json(info)
      : problem(410, 'INVITATION_INVALID', 'This invitation is invalid.', `/invitations/${params.token}`)
  }),

  http.post(`${BASE}/invitations/:token/accept`, async ({ request, params }) => {
    const instance = `/invitations/${params.token}/accept`
    const b = (await request.json().catch(() => null)) as Record<string, string> | null
    if (!b?.username || !b.firstName || !b.lastName || (b.password ?? '').length < 10) {
      return problem(400, 'VALIDATION_ERROR', 'All fields are required; the password needs at least 10 characters.', instance)
    }
    const result = acceptInvitation(String(params.token), b.username, b.firstName, b.lastName)
    if ('error' in result) return problem(result.error.status, result.error.code, result.error.detail, instance)
    return HttpResponse.json(result.user, { status: 201 })
  }),

  http.post(`${BASE}/auth/password-reset`, async ({ request }) => {
    const body = (await request.json().catch(() => null)) as { email?: string } | null
    if (!body?.email) return problem(400, 'VALIDATION_ERROR', 'email is required.', '/auth/password-reset')
    return new HttpResponse(null, { status: 202 })  // always, whether the address is registered or not
  }),

  http.post(`${BASE}/auth/password-reset/:token`, async ({ request, params }) => {
    const instance = `/auth/password-reset/${params.token}`
    const body = (await request.json().catch(() => null)) as { password?: string } | null
    if ((body?.password ?? '').length < 10) return problem(400, 'VALIDATION_ERROR', 'The password needs at least 10 characters.', instance)
    return useResetToken(String(params.token))
      ? new HttpResponse(null, { status: 204 })
      : problem(410, 'RESET_TOKEN_INVALID', 'This link is invalid.', instance)
  }),

  http.get(`${BASE}/admin/bookings`, ({ request }) => {
    const instance = '/admin/bookings'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const url = new URL(request.url)
    const p = paging(url, instance)
    if (p instanceof Response) return p
    const q = (k: string) => url.searchParams.get(k)
    return HttpResponse.json(listAll({ status: q('status'), resourceId: q('resourceId'), from: q('from'), to: q('to'), ...p }))
  }),

  // ---- FR-03.01 / FR-03.02 resource administration (ADMIN; the mock does not check the role) ----

  http.get(`${BASE}/admin/resources`, ({ request }) => {
    const instance = '/admin/resources'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const url = new URL(request.url)
    const p = paging(url, instance)
    if (p instanceof Response) return p
    const status = url.searchParams.get('status')
    if (status && status !== 'ACTIVE' && status !== 'INACTIVE') {
      return problem(400, 'VALIDATION_ERROR', 'status must be ACTIVE or INACTIVE.', instance)
    }
    return HttpResponse.json(listAdminResources({
      status: (status as 'ACTIVE' | 'INACTIVE' | null) ?? undefined, q: url.searchParams.get('q') ?? undefined, ...p,
    }))
  }),

  http.get(`${BASE}/admin/resources/:id`, ({ request, params }) => {
    const instance = `/admin/resources/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const resource = getAdminResource(Number(params.id))
    return resource ? HttpResponse.json(resource) : problem(404, 'NOT_FOUND', 'Resource not found.', instance)
  }),

  http.post(`${BASE}/admin/resources`, async ({ request }) => {
    const instance = '/admin/resources'
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as ResourceRequest | null
    const error = validateRequest(body)
    if (error) return problem(400, 'VALIDATION_ERROR', error, instance)
    return HttpResponse.json(createAdminResource(body!), { status: 201 })
  }),

  http.put(`${BASE}/admin/resources/:id`, async ({ request, params }) => {
    const instance = `/admin/resources/${params.id}`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as ResourceRequest | null
    const error = validateRequest(body)
    if (error) return problem(400, 'VALIDATION_ERROR', error, instance)
    const updated = updateAdminResource(Number(params.id), body!)
    return updated ? HttpResponse.json(updated) : problem(404, 'NOT_FOUND', 'Resource not found.', instance)
  }),

  http.patch(`${BASE}/admin/resources/:id/status`, async ({ request, params }) => {
    const instance = `/admin/resources/${params.id}/status`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { status?: unknown } | null
    if (body?.status !== 'ACTIVE' && body?.status !== 'INACTIVE') {
      return problem(400, 'VALIDATION_ERROR', 'status must be ACTIVE or INACTIVE.', instance)
    }
    const result = setAdminResourceStatus(Number(params.id), body.status)
    return result ? HttpResponse.json(result) : problem(404, 'NOT_FOUND', 'Resource not found.', instance)
  }),

  // ---- FR-03.05 walk-in -----------------------------------------------------------------------

  http.get(`${BASE}/resources/:id/walk-in`, ({ request, params }) => {
    const instance = `/resources/${params.id}/walk-in`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const id = Number(params.id)
    if (!resourceDetails.some((r) => r.id === id)) return problem(404, 'NOT_FOUND', 'Resource not found.', instance)
    const { resource, startMs, windowEndMs } = walkInWindow(id)
    const start = toZoneIso(startMs, resource.timeZone)
    if (windowEndMs === null) return HttpResponse.json({ start, freeUntil: null, durations: [] })
    const blocking = blockingBookings(id).filter((b) => b.startMs < windowEndMs && b.endMs > startMs)
    if (blocking.some((b) => b.startMs <= startMs)) return HttpResponse.json({ start, freeUntil: null, durations: [] })
    const freeUntilMs = Math.min(windowEndMs, ...blocking.map((b) => b.startMs))
    return HttpResponse.json({
      start,
      freeUntil: toZoneIso(freeUntilMs, resource.timeZone),
      durations: WALK_IN_DURATIONS.filter((m) => startMs + m * 60_000 <= freeUntilMs),
    })
  }),

  http.post(`${BASE}/resources/:id/walk-in`, async ({ request, params }) => {
    const instance = `/resources/${params.id}/walk-in`
    if (!request.headers.get('Authorization')) return unauthorized(instance)
    const body = (await request.json().catch(() => null)) as { durationMinutes?: unknown } | null
    const minutes = body?.durationMinutes
    if (typeof minutes !== 'number' || !WALK_IN_DURATIONS.includes(minutes)) {
      return problem(400, 'VALIDATION_ERROR', 'durationMinutes must be one of [30, 60, 90, 120].', instance)
    }
    const id = Number(params.id)
    if (!resourceDetails.some((r) => r.id === id)) return problem(404, 'NOT_FOUND', 'Resource not found.', instance)
    const { startMs, windowEndMs } = walkInWindow(id)
    const endMs = startMs + minutes * 60_000
    if (windowEndMs === null || endMs > windowEndMs) {
      return problem(409, 'OUTSIDE_AVAILABILITY', 'This time is not bookable for you.', instance)
    }
    if (findOverlap(id, startMs, endMs)) {
      return problem(409, 'BOOKING_OVERLAP', 'The resource is already booked at this time.', instance)
    }
    const stored = createStored(id, startMs, endMs)
    return HttpResponse.json(toDto(stored), { status: 201, headers: { Location: `/bookings/${stored.id}` } })
  }),
]
