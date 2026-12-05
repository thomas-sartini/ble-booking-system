// Shapes from docs/api/booking-api.md §3 (binding contract).

export type Role = 'STUDENT' | 'STAFF' | 'ADMIN'
export type ResourceType = 'MOBILE' | 'FIXED'
export type BookingStatus = 'BOOKED' | 'CHECKED_IN' | 'COMPLETED' | 'CANCELLED' | 'NO_SHOW'
export type SlotStatus = 'AVAILABLE' | 'BOOKED' | 'BOOKED_BY_ME' | 'PAST'
export type DayName =
  | 'MONDAY'
  | 'TUESDAY'
  | 'WEDNESDAY'
  | 'THURSDAY'
  | 'FRIDAY'
  | 'SATURDAY'
  | 'SUNDAY'

export interface ResourceSummary {
  id: number
  name: string
  description: string | null
  type: ResourceType
  position: string | null
  pricePerHour: string
}

export interface WeeklyWindow {
  dayOfWeek: DayName
  start: string
  end: string
}

export interface ResourceDetails extends ResourceSummary {
  timeZone: string
  windows: WeeklyWindow[]
}

export interface Slot {
  start: string
  end: string
  status: SlotStatus
}

export interface DayAvailability {
  date: string
  slots: Slot[]
}

export interface Availability {
  resourceId: number
  timeZone: string
  slotMinutes: number
  from: string
  to: string
  days: DayAvailability[]
}

export interface BookingResource {
  id: number
  name: string
  type: ResourceType
  position: string | null
}

export interface Booking {
  id: number
  resource: BookingResource
  start: string
  end: string
  status: BookingStatus
  price: string
  currency: 'CHF'
  cancellable: boolean
  createdAt: string
  /** Terminal time of the check-in (ble-protocol.md §13.2); null or absent until set. */
  actualStart?: string | null
  /** Terminal time of the check-out / AUTO_END, or the booked end for MISSING_CHECKOUT. */
  actualEnd?: string | null
  endReason?: BookingEndReason | null
}

export interface CreateBookingRequest {
  resourceId: number
  start: string
  end: string
}

export type BookingScope = 'upcoming' | 'past' | 'all'

// ---- BLE access (docs/api/ble-protocol.md §12, §13.2) -------------------------------------------

/** Why a booking became COMPLETED (§13.2, §13.3). */
export type BookingEndReason = 'CHECK_OUT' | 'AUTO_END' | 'MISSING_CHECKOUT'

/** Device key of the caller (§12.1). Times are UTC instants. */
export interface Device {
  id: number
  keyId: string
  name: string
  createdAt: string
  revokedAt: string | null
}

export type TerminalStatus = 'ACTIVE' | 'INACTIVE' | 'REMOVED'

/** Terminal in the admin API (§12.4). Times are UTC instants. */
export interface Terminal {
  id: number
  resourceId: number
  resourceName: string
  status: TerminalStatus
  publicKeyFingerprint: string
  lastEventNumber: number | null
  lastReceiptAt: string | null
  createdAt: string
}

export interface RegisterTerminalRequest {
  resourceId: number
  publicKey: string
}

/** Returned once by POST /admin/terminals (§15.1); the backend does not keep it. */
export interface ProvisioningBundle {
  terminalId: number
  resourceId: number
  backendKeys: { kid: string; publicKey: string }[]
  time: number
}

export type ReceiptAction = 'CHECK_IN' | 'CHECK_OUT' | 'AUTO_END'

export type ReceiptConflictReason =
  | 'LATE_SYNC'
  | 'BOOKING_CANCELLED'
  | 'ALREADY_STARTED'
  | 'AUTO_END'
  | 'OUT_OF_ORDER'
  | 'LATE_CHECKOUT'
  | 'ALREADY_ENDED'
  | 'WRONG_DEVICE'
  | 'UNTRUSTED_TIME'

/** Receipt conflict (§12.4): `tid` terminal, `en` event number, `act` action, `bid` booking. */
export interface ReceiptConflict {
  /** UUID of the stored receipt. */
  receiptId: string
  tid: number
  en: number
  act: ReceiptAction
  bid: number
  reason: ReceiptConflictReason
  receivedAt: string
  /** Set once an admin resolved it; null in the open list. */
  resolvedAt?: string | null
}
