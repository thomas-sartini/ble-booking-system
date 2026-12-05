import type {
  Device, ProvisioningBundle, ReceiptConflict, Terminal, TerminalStatus,
} from '../services/types'
import { resourceDetails } from './fixtures'

// In-memory devices, terminals and receipt conflicts of the mock backend (ble-protocol.md §12.1, §12.4).
// Tests reset it after every test (src/test/setup.ts).

interface StoredTerminal extends Terminal {
  publicKey: string
}

interface StoredConflict extends ReceiptConflict {
  resolvedAt: string | null
  resolvedNote: string | null
}

let devices: Device[] = []
let terminals: StoredTerminal[] = []
let conflicts: StoredConflict[] = []
let nextDeviceId = 1
let nextTerminalId = 1

export function resetBle() {
  devices = []
  terminals = []
  conflicts = []
  nextDeviceId = 1
  nextTerminalId = 1
}

const iso = (ms = Date.now()) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z')

// ---- Devices ------------------------------------------------------------------------------------

/** Own devices, newest first. */
export function listDevices(): Device[] {
  return [...devices].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt) || b.id - a.id)
}

export function revokeDevice(id: number): 'ok' | 'not-found' {
  const device = devices.find((d) => d.id === id)
  if (!device) return 'not-found'
  device.revokedAt ??= iso()
  return 'ok'
}

export function seedDevice(options: { name: string; createdAt: string; revokedAt?: string | null }): number {
  const id = nextDeviceId++
  devices.push({
    id, keyId: `dkid-${String(id).padStart(18, '0')}`, name: options.name,
    createdAt: options.createdAt, revokedAt: options.revokedAt ?? null,
  })
  return id
}

// ---- Terminals ----------------------------------------------------------------------------------

/** b64u SEC1 uncompressed P-256 point: 65 bytes → 87 chars, first byte 0x04 ("BA" prefix). */
export const isPublicKeyShape = (key: string) => /^BA[A-Za-z0-9_-]{85}$/.test(key)

const fingerprintOf = (key: string) => key.slice(2, 24)

export const MOCK_BACKEND_KEY = { kid: 'tk-2026-11', publicKey: `BA${'k'.repeat(85)}` }

export function listTerminals(): Terminal[] {
  return terminals.map(toTerminalDto)
}

function toTerminalDto({ publicKey: _key, ...dto }: StoredTerminal): Terminal {
  return { ...dto }
}

export type RegisterResult =
  | { ok: true; bundle: ProvisioningBundle }
  | { ok: false; code: 'NOT_FOUND' | 'TERMINAL_EXISTS' }

export function registerTerminal(resourceId: number, publicKey: string): RegisterResult {
  const resource = resourceDetails.find((r) => r.id === resourceId)
  if (!resource) return { ok: false, code: 'NOT_FOUND' }
  if (terminals.some((t) => t.resourceId === resourceId && t.status !== 'REMOVED')) {
    return { ok: false, code: 'TERMINAL_EXISTS' }
  }
  const terminal: StoredTerminal = {
    id: nextTerminalId++, resourceId, resourceName: resource.name, status: 'ACTIVE',
    publicKeyFingerprint: fingerprintOf(publicKey), lastEventNumber: null, lastReceiptAt: null,
    createdAt: iso(), publicKey,
  }
  terminals.push(terminal)
  return {
    ok: true,
    bundle: { terminalId: terminal.id, resourceId, backendKeys: [MOCK_BACKEND_KEY], time: Math.floor(Date.now() / 1000) },
  }
}

export type StatusResult = { ok: true; terminal: Terminal } | { ok: false; code: 'NOT_FOUND' | 'VALIDATION_ERROR' }

export function setTerminalStatus(id: number, status: TerminalStatus): StatusResult {
  const terminal = terminals.find((t) => t.id === id)
  if (!terminal) return { ok: false, code: 'NOT_FOUND' }
  if (terminal.status === 'REMOVED' && status !== 'REMOVED') return { ok: false, code: 'VALIDATION_ERROR' }
  terminal.status = status
  return { ok: true, terminal: toTerminalDto(terminal) }
}

export function seedTerminal(options: {
  resourceId: number
  status?: TerminalStatus
  lastEventNumber?: number | null
  lastReceiptAt?: string | null
  createdAt?: string
}): number {
  const resource = resourceDetails.find((r) => r.id === options.resourceId)!
  const id = nextTerminalId++
  const publicKey = `BA${String(id).padStart(85, 'x')}`
  terminals.push({
    id, resourceId: resource.id, resourceName: resource.name, status: options.status ?? 'ACTIVE',
    publicKeyFingerprint: fingerprintOf(publicKey), lastEventNumber: options.lastEventNumber ?? null,
    lastReceiptAt: options.lastReceiptAt ?? null, createdAt: options.createdAt ?? iso(), publicKey,
  })
  return id
}

// ---- Receipt conflicts --------------------------------------------------------------------------

function toConflictDto({ resolvedNote: _note, ...dto }: StoredConflict): ReceiptConflict {
  return { ...dto }
}

/** Open conflicts, oldest first. */
export function listOpenConflicts(): ReceiptConflict[] {
  return conflicts
    .filter((c) => c.resolvedAt === null)
    .sort((a, b) => Date.parse(a.receivedAt) - Date.parse(b.receivedAt))
    .map(toConflictDto)
}

/** Idempotent like the backend: a resolved conflict keeps its time and note. */
export function resolveConflict(receiptId: string, note: string): ReceiptConflict | null {
  const conflict = conflicts.find((c) => c.receiptId === receiptId)
  if (!conflict) return null
  if (conflict.resolvedAt === null) {
    conflict.resolvedAt = iso()
    conflict.resolvedNote = note
  }
  return toConflictDto(conflict)
}

export function seedConflict(conflict: Omit<ReceiptConflict, 'resolvedAt'>): void {
  conflicts.push({ ...conflict, resolvedAt: null, resolvedNote: null })
}

/** A few entries for `VITE_USE_MOCKS=true npm run dev`. */
export function seedDemoBle(now = Date.now()): void {
  const day = 86_400_000
  seedDevice({ name: 'Pixel 8', createdAt: iso(now - 30 * day), revokedAt: iso(now - 2 * day) })
  seedDevice({ name: 'iPhone 15', createdAt: iso(now - 3 * day) })
  const tid = seedTerminal({ resourceId: 1, lastEventNumber: 42, lastReceiptAt: iso(now - 3_600_000), createdAt: iso(now - 20 * day) })
  seedTerminal({ resourceId: 2, status: 'INACTIVE', createdAt: iso(now - 10 * day) })
  seedConflict({ receiptId: '7d4c2f0e-5b1a-4c8e-9f3d-2a6b8c0d1e2f', tid, en: 41, act: 'AUTO_END', bid: 2, reason: 'AUTO_END', receivedAt: iso(now - 7_200_000) })
}
