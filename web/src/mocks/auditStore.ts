import type { AuditLogEntry, AuditOutcome, Page } from '../services/types'

// In-memory audit log of the mock backend (FR-07.04). Tests reset it after every test (src/test/setup.ts).

let entries: AuditLogEntry[] = []
let nextId = 1

export function resetAudit() {
  entries = []
  nextId = 1
}

export interface AuditQuery {
  action?: string | null
  outcome?: string | null
  actorId?: string | null
  from?: string | null
  to?: string | null
  page: number
  size: number
}

/** Newest first, like the backend; `to` is exclusive. */
export function listAudit(q: AuditQuery): Page<AuditLogEntry> {
  const from = q.from ? Date.parse(q.from) : -Infinity
  const to = q.to ? Date.parse(q.to) : Infinity
  const matching = entries
    .filter((e) => (!q.action || e.action === q.action)
      && (!q.outcome || e.outcome === q.outcome)
      && (!q.actorId || String(e.actorId) === q.actorId)
      && Date.parse(e.timestamp) >= from && Date.parse(e.timestamp) < to)
    .sort((a, b) => Date.parse(b.timestamp) - Date.parse(a.timestamp) || b.id - a.id)
  return {
    items: matching.slice(q.page * q.size, (q.page + 1) * q.size),
    total: matching.length,
    page: q.page,
    size: q.size,
  }
}

export function seedAuditEntry(entry: Partial<AuditLogEntry> & { action: string; timestamp: string }): number {
  const id = nextId++
  entries.push({
    id,
    actorId: null,
    actorUsername: null,
    targetEntity: 'TERMINAL',
    targetId: null,
    outcome: 'SUCCESS' as AuditOutcome,
    details: {},
    ...entry,
  })
  return id
}
