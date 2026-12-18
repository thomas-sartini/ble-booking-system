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
  /** Longest allowed booking, as configured in the backend (D7). */
  maxDurationMinutes: number
  /** How many days ahead a booking may start, as configured in the backend (D8). */
  horizonDays: number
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

// ---- Admin lists and walk-in (FR-07.04, FR-04.05, FR-03.05) --------------------------------------

/** One page of an admin list. `page` is zero-based; `total` counts all matching entries. */
export interface Page<T> {
  items: T[]
  total: number
  page: number
  size: number
}

export type AuditOutcome = 'SUCCESS' | 'FAILURE' | 'SECURITY' | 'WARNING'

/** Audit log entry (FR-07.04). `timestamp` is a UTC instant. */
export interface AuditLogEntry {
  id: number
  timestamp: string
  actorId: number | null
  actorUsername: string | null
  action: string
  targetEntity: string
  targetId: number | null
  outcome: AuditOutcome
  details: Record<string, unknown>
}

/** Optional filters; `from`/`to` are ISO-8601 instants with offset, `to` is exclusive. */
export interface AuditLogFilter {
  action?: string
  outcome?: AuditOutcome
  actorId?: number
  from?: string
  to?: string
}

export interface BookingOwner {
  id: number
  username: string | null
  email: string | null
}

/** A booking of any user in the admin list (FR-04.05). Times in the booking zone, like Booking. */
export interface AdminBooking extends Omit<Booking, 'cancellable'> {
  owner: BookingOwner
}

/** Optional filters; bookings that overlap [from, to) are returned. */
export interface AdminBookingFilter {
  status?: BookingStatus
  resourceId?: number
  from?: string
  to?: string
}

/** The walk-in possible right now (FR-03.05). `freeUntil` is null while the resource is not free. */
export interface WalkInOptions {
  start: string
  freeUntil: string | null
  durations: number[]
}

// ---- Resource administration (FR-03.01, FR-03.02) -----------------------------------------------

export type ResourceStatus = 'ACTIVE' | 'INACTIVE'
/** Roles a window can be for. Admins may book in every window. */
export type WindowRole = 'STUDENT' | 'STAFF'

/** The current (not removed) terminal of a resource. */
export interface AdminResourceTerminal {
  id: number
  status: TerminalStatus
}

/** Resource in the admin list, in any status. */
export interface AdminResourceSummary extends ResourceSummary {
  status: ResourceStatus
  terminal: AdminResourceTerminal | null
}

export interface AdminWindow extends WeeklyWindow {
  permittedRole: WindowRole
}

export interface AdminResourceDetails extends AdminResourceSummary {
  timeZone: string
  windows: AdminWindow[]
}

/** Body of POST and PUT /admin/resources; a PUT replaces all windows. */
export interface ResourceRequest {
  name: string
  description: string | null
  type: ResourceType
  position: string | null
  pricePerHour: string
  windows: AdminWindow[]
}

export interface AdminResourceFilter {
  status?: ResourceStatus
  q?: string
}

export interface ResourceStatusResult {
  id: number
  status: ResourceStatus
  cancelledBookings: number
}

// ---- Users, invitations and password reset (FR-01.01, FR-01.03, FR-01.05) -------------------------

/** DEACTIVATED accounts cannot sign in; INVITED is never set through the admin API. */
export type AccountStatus = 'ACTIVE' | 'DEACTIVATED' | 'INVITED'

/** A user in the admin list. `createdAt` is a UTC instant. */
export interface AdminUser {
  id: number
  email: string
  username: string | null
  firstName: string
  lastName: string
  role: Role
  status: AccountStatus
  createdAt: string
}

export interface AdminUserFilter {
  role?: Role
  status?: AccountStatus
  q?: string
}

/** Fields that are left out stay as they are. `status` is ACTIVE or DEACTIVATED. */
export interface UpdateUserRequest {
  firstName?: string
  lastName?: string
  role?: Role
  status?: 'ACTIVE' | 'DEACTIVATED'
}

// ---- Invoices (FR-06) ---------------------------------------------------------------------------

export type InvoiceStatus = 'DUE' | 'PENDING' | 'PAID'
export type InvoicePositionKind =
  | 'USAGE'
  | 'OVERTIME'
  | 'NO_SHOW'
  | 'BOOKED_USAGE'
  | 'MISSING_CHECKOUT_FEE'
  | 'ROUNDING'

export interface InvoicePosition {
  kind: InvoicePositionKind
  label: string
  quantityMinutes: number | null
  rate: string | null
  amount: string
}

export interface Invoice {
  id: number
  invoiceNumber: string
  bookingId: number
  userId: number
  finalPrice: string
  status: InvoiceStatus
  createdAt: string
  dueDate: string
  paidAt: string | null
  qrReference: string
  positions: InvoicePosition[]
  resourceName: string
  bookedStart: string
  bookedEnd: string
  actualStart: string | null
  actualEnd: string | null
  endReason: string | null
  userName: string | null
  userEmail: string | null
}

export interface AdminInvoiceFilter {
  status?: InvoiceStatus
  userId?: number
}

/** An open invitation (not used, not revoked, not expired). The token is only in the mail. */
export interface Invitation {
  id: number
  email: string
  role: Role
  createdAt: string
  expiresAt: string
}

/** What happened to one row of a bulk invitation. Only CREATED sends an email. */
export type BulkInvitationStatus = 'CREATED' | 'USER_EXISTS' | 'DUPLICATE' | 'INVALID'

export interface BulkInvitationRow {
  /** 1-based position in the request. */
  position: number
  /** Trimmed, lower case; empty if the row had none. */
  email: string
  /** Null if the row had no valid role. */
  role: Role | null
  status: BulkInvitationStatus
  /** Why the row failed; null for CREATED. */
  message: string | null
}

/** One row per requested row, in the order of the request. */
export interface BulkInvitationResult {
  created: number
  failed: number
  rows: BulkInvitationRow[]
}

/** What the registration page shows for a valid token. */
export interface InvitationInfo {
  email: string
  role: Role
}

export interface AcceptInvitationRequest {
  username: string
  firstName: string
  lastName: string
  password: string
}
