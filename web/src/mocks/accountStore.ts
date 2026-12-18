import type {
  AccountStatus, AdminUser, AdminUserFilter, BulkInvitationResult, BulkInvitationRow, Invitation, InvitationInfo, Page, Role,
  UpdateUserRequest,
} from '../services/types'

// In-memory accounts of the mock backend: users (FR-01.03), invitations (FR-01.01) and password reset tokens
// (FR-01.05). The signed-in admin of the tests is user 1 ("Ada Admin"). Tests reset it after every test
// (src/test/setup.ts).

export const ACTOR_ID = 1
const NOW = '2026-11-16T09:00:00Z'

type StoredInvitation = Invitation & { token: string }

const seedUsers = (): AdminUser[] => [{
  id: ACTOR_ID, email: 'admin@example.com', username: 'admin', firstName: 'Ada', lastName: 'Admin', role: 'ADMIN',
  status: 'ACTIVE', createdAt: NOW,
}]

let users = seedUsers()
let invitations: StoredInvitation[] = []
let resetTokens = new Set<string>()
let nextUserId = 2
let nextInvitationId = 1

export function resetAccounts() {
  users = seedUsers()
  invitations = []
  resetTokens = new Set()
  nextUserId = 2
  nextInvitationId = 1
}

export function seedUser(user: Partial<AdminUser> & { firstName: string; lastName: string }): AdminUser {
  const id = user.id ?? nextUserId++
  const stored: AdminUser = {
    email: `${user.firstName}.${user.lastName}@example.com`.toLowerCase(),
    username: user.firstName.toLowerCase(),
    role: 'STUDENT',
    status: 'ACTIVE',
    createdAt: NOW,
    ...user,
    id,
  }
  users.push(stored)
  return stored
}

export function seedInvitation(i: { email: string; role?: Role; token?: string; expiresAt?: string }): StoredInvitation {
  const id = nextInvitationId++
  const stored: StoredInvitation = {
    id, email: i.email, role: i.role ?? 'STUDENT', createdAt: NOW,
    expiresAt: i.expiresAt ?? '2026-11-19T09:00:00Z', token: i.token ?? `invite-token-${id}`,
  }
  invitations.push(stored)
  return stored
}

export function seedResetToken(token: string) {
  resetTokens.add(token)
}

export const getUser = (id: number) => users.find((u) => u.id === id)

export interface UserQuery extends AdminUserFilter {
  page: number
  size: number
}

/** Sorted by last name, first name, id; `q` matches email, username and names like the backend. */
export function listUsers(q: UserQuery): Page<AdminUser> {
  const needle = q.q?.trim().toLowerCase()
  const matching = users
    .filter((u) => (!q.role || u.role === q.role) && (!q.status || u.status === q.status)
      && (!needle || [u.email, u.username ?? '', u.firstName, u.lastName].some((f) => f.toLowerCase().includes(needle))))
    .sort((a, b) => a.lastName.localeCompare(b.lastName) || a.firstName.localeCompare(b.firstName) || a.id - b.id)
  return { items: matching.slice(q.page * q.size, (q.page + 1) * q.size), total: matching.length, page: q.page, size: q.size }
}

export type UpdateResult = { user: AdminUser } | { error: { status: number; code: string; detail: string } }

/** The backend rules: names 1–50 chars, no self deactivation or demotion, the last active admin stays. */
export function updateUser(id: number, request: UpdateUserRequest): UpdateResult {
  const user = getUser(id)
  if (!user) return { error: { status: 404, code: 'NOT_FOUND', detail: 'User not found.' } }
  for (const name of [request.firstName, request.lastName]) {
    if (name !== undefined && (!name.trim() || name.trim().length > 50)) {
      return { error: { status: 400, code: 'VALIDATION_ERROR', detail: 'Names must be between 1 and 50 characters.' } }
    }
  }
  const role = request.role ?? user.role
  const status: AccountStatus = request.status ?? user.status
  const wasActiveAdmin = user.role === 'ADMIN' && user.status === 'ACTIVE'
  if (wasActiveAdmin && (role !== 'ADMIN' || status !== 'ACTIVE')) {
    if (id === ACTOR_ID) return { error: { status: 409, code: 'SELF_CHANGE_FORBIDDEN', detail: 'You cannot deactivate or demote your own account.' } }
    if (!users.some((u) => u.id !== id && u.role === 'ADMIN' && u.status === 'ACTIVE')) {
      return { error: { status: 409, code: 'LAST_ADMIN', detail: 'The last active admin cannot be deactivated or demoted.' } }
    }
  }
  user.firstName = request.firstName?.trim() ?? user.firstName
  user.lastName = request.lastName?.trim() ?? user.lastName
  user.role = role
  user.status = status
  return { user }
}

export const listInvitations = (page: number, size: number): Page<Invitation> => {
  const open = [...invitations].sort((a, b) => b.id - a.id).map(({ token: _token, ...i }) => i)
  return { items: open.slice(page * size, (page + 1) * size), total: open.length, page, size }
}

export function createInvitation(email: string, role: Role): Invitation | 'EXISTS' {
  const address = email.trim().toLowerCase()
  if (users.some((u) => u.email.toLowerCase() === address)) return 'EXISTS'
  invitations = invitations.filter((i) => i.email !== address)  // an earlier open invitation is replaced
  const { token: _token, ...created } = seedInvitation({ email: address, role })
  return created
}

const MOCK_EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/

/** Like the backend: every row on its own, in the order of the request, the first of a repeated address counts. */
export function createInvitations(rows: { email?: string; role?: string }[]): BulkInvitationResult {
  const seen = new Set<string>()
  const results: BulkInvitationRow[] = rows.map((row, index) => {
    const email = (row.email ?? '').trim().toLowerCase()
    const role = (['STUDENT', 'STAFF', 'ADMIN'] as const).find((r) => r === (row.role ?? '').trim().toUpperCase()) ?? null
    const base = { position: index + 1, email, role }
    if (!MOCK_EMAIL.test(email) || role === null) {
      return { ...base, status: 'INVALID', message: 'The email address is not valid or the role is unknown.' }
    }
    if (seen.has(email)) return { ...base, status: 'DUPLICATE', message: 'This address is in an earlier row. Only the first one counts.' }
    seen.add(email)
    if (createInvitation(email, role) === 'EXISTS') {
      return { ...base, status: 'USER_EXISTS', message: 'A user with this email address already exists.' }
    }
    return { ...base, status: 'CREATED', message: null }
  })
  const created = results.filter((r) => r.status === 'CREATED').length
  return { created, failed: results.length - created, rows: results }
}

export function revokeInvitation(id: number): boolean {
  const before = invitations.length
  invitations = invitations.filter((i) => i.id !== id)
  return invitations.length < before
}

export function findInvitation(token: string): InvitationInfo | undefined {
  const found = invitations.find((i) => i.token === token)
  return found && { email: found.email, role: found.role }
}

export type AcceptResult = { user: AdminUser } | { error: { status: number; code: string; detail: string } }

export function acceptInvitation(token: string, username: string, firstName: string, lastName: string): AcceptResult {
  const invitation = invitations.find((i) => i.token === token)
  if (!invitation) return { error: { status: 410, code: 'INVITATION_INVALID', detail: 'This invitation is invalid.' } }
  if (users.some((u) => u.username?.toLowerCase() === username.toLowerCase())) {
    return { error: { status: 409, code: 'USER_EXISTS', detail: 'This username is already taken.' } }
  }
  invitations = invitations.filter((i) => i.token !== token)
  return { user: seedUser({ email: invitation.email, username, firstName, lastName, role: invitation.role }) }
}

/** True if the token was valid; it is used up. */
export function useResetToken(token: string): boolean {
  return resetTokens.delete(token)
}
