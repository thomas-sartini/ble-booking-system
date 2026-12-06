import type {
  AdminResourceDetails, AdminResourceFilter, AdminResourceSummary, AdminWindow, Page, ResourceRequest, ResourceStatus,
  ResourceStatusResult,
} from '../services/types'
import { cancelFutureBooked } from './bookingStore'
import { listTerminals } from './bleStore'
import { resourceDetails } from './fixtures'

// In-memory resources of the admin API (FR-03.01, FR-03.02). Seeded from the fixtures plus the INACTIVE "Old Beamer".
// Tests reset it after every test (src/test/setup.ts). The public catalog mock does not follow these changes.

const SLOT_MINUTES = 30
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']

type Stored = Omit<AdminResourceDetails, 'terminal'>

const seed = (): Stored[] => [
  ...resourceDetails.map((r): Stored => ({
    ...r,
    status: 'ACTIVE',
    windows: r.windows.map((w): AdminWindow => ({ ...w, permittedRole: r.id === 3 ? 'STAFF' : 'STUDENT' })),
  })),
  {
    id: 4, name: 'Old Beamer', description: 'Retired projector', type: 'MOBILE', position: 'Building A, storage',
    pricePerHour: '2.00', status: 'INACTIVE', timeZone: 'Europe/Zurich', windows: [],
  },
]

let resources: Stored[] = seed()
let nextId = 5

export function resetAdminResources() {
  resources = seed()
  nextId = 5
}

function withTerminal(r: Stored): AdminResourceDetails {
  const t = listTerminals().find((x) => x.resourceId === r.id && x.status !== 'REMOVED')
  return { ...r, windows: [...r.windows], terminal: t ? { id: t.id, status: t.status } : null }
}

export function listAdminResources(filter: AdminResourceFilter & { page: number; size: number }): Page<AdminResourceSummary> {
  const q = filter.q?.trim().toLowerCase()
  const matching = resources
    .filter((r) => (!filter.status || r.status === filter.status) && (!q || r.name.toLowerCase().includes(q)))
    .sort((a, b) => a.name.localeCompare(b.name) || a.id - b.id)
  return {
    items: matching.slice(filter.page * filter.size, (filter.page + 1) * filter.size).map((r) => {
      const { windows: _windows, timeZone: _zone, ...summary } = withTerminal(r)
      return summary
    }),
    total: matching.length, page: filter.page, size: filter.size,
  }
}

export function getAdminResource(id: number): AdminResourceDetails | null {
  const r = resources.find((x) => x.id === id)
  return r ? withTerminal(r) : null
}

const minutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5))

/** The first problem as the backend words it (ResourceRequestValidator), or null. */
export function validateRequest(body: Partial<ResourceRequest> | null): string | null {
  if (!body) return 'A request body is required.'
  const name = typeof body.name === 'string' ? body.name.trim() : ''
  if (!name || name.length > 100) return 'name must be between 1 and 100 characters.'
  if (body.type !== 'MOBILE' && body.type !== 'FIXED') return 'type must be MOBILE or FIXED.'
  const price = Number(body.pricePerHour)
  if (body.pricePerHour === undefined || body.pricePerHour === null || Number.isNaN(price)) return 'pricePerHour is required.'
  if (price < 0) return 'pricePerHour must not be negative.'
  if (!/^\d+(\.\d{1,2})?$/.test(String(body.pricePerHour))) return 'pricePerHour must have at most 2 decimals.'
  if (!Array.isArray(body.windows)) return 'windows is required, use an empty list for none.'
  for (const [i, w] of body.windows.entries()) {
    const label = `Window ${i + 1}: `
    if (!DAYS.includes(w.dayOfWeek)) return `${label}dayOfWeek must be MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY or SUNDAY.`
    if (!/^\d{2}:\d{2}$/.test(w.start ?? '')) return `${label}start must be a time like 08:00 (HH:mm).`
    if (!/^\d{2}:\d{2}$/.test(w.end ?? '')) return `${label}end must be a time like 08:00 (HH:mm).`
    if (minutes(w.start) >= minutes(w.end)) return `${label}start must be before end.`
    if (minutes(w.start) % SLOT_MINUTES !== 0 || minutes(w.end) % SLOT_MINUTES !== 0) {
      return `${label}start and end must lie on the ${SLOT_MINUTES}-minute slot grid.`
    }
    if (w.permittedRole !== 'STUDENT' && w.permittedRole !== 'STAFF') return `${label}permittedRole must be STUDENT or STAFF.`
  }
  const windows = body.windows
  for (let i = 0; i < windows.length; i++) {
    for (let j = i + 1; j < windows.length; j++) {
      const a = windows[i]
      const b = windows[j]
      if (a.dayOfWeek === b.dayOfWeek && a.permittedRole === b.permittedRole
        && minutes(a.start) < minutes(b.end) && minutes(b.start) < minutes(a.end)) {
        return `Windows ${i + 1} and ${j + 1} overlap on ${a.dayOfWeek.toLowerCase()} for ${a.permittedRole}.`
      }
    }
  }
  return null
}

function fields(body: ResourceRequest) {
  return {
    name: body.name.trim(),
    description: body.description?.trim() || null,
    type: body.type,
    position: body.position?.trim() || null,
    pricePerHour: Number(body.pricePerHour).toFixed(2),
    windows: [...body.windows].sort((a, b) => DAYS.indexOf(a.dayOfWeek) - DAYS.indexOf(b.dayOfWeek)
      || a.start.localeCompare(b.start) || a.permittedRole.localeCompare(b.permittedRole)),
  }
}

export function createAdminResource(body: ResourceRequest): AdminResourceDetails {
  const stored: Stored = { id: nextId++, status: 'ACTIVE', timeZone: 'Europe/Zurich', ...fields(body) }
  resources.push(stored)
  return withTerminal(stored)
}

export function updateAdminResource(id: number, body: ResourceRequest): AdminResourceDetails | null {
  const index = resources.findIndex((r) => r.id === id)
  if (index < 0) return null
  resources[index] = { ...resources[index], ...fields(body) }
  return withTerminal(resources[index])
}

export function setAdminResourceStatus(id: number, status: ResourceStatus): ResourceStatusResult | null {
  const r = resources.find((x) => x.id === id)
  if (!r) return null
  if (r.status === status) return { id, status, cancelledBookings: 0 }
  r.status = status
  return { id, status, cancelledBookings: status === 'INACTIVE' ? cancelFutureBooked(id) : 0 }
}
