import type { Role } from '@/services/types'
import { ROLE_VALUES } from '@/utils/roles'

/** Bigger files are refused before they are read: 200 rows are a few kB. */
export const MAX_CSV_BYTES = 256 * 1024

/** What the admin can download and fill in. */
export const CSV_TEMPLATE = 'email,role\nanna.muster@example.com,STUDENT\nben.beispiel@example.com,STAFF\n'

export interface CsvInvitationRow {
  /** 1-based number of the row in the file, counted without the header and without empty lines. */
  row: number
  email: string
  /** The role of the row, or the default role if the file has no role for it. */
  role: Role
  /** Why the row is not sent; null if it is. */
  problem: string | null
}

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
const MAX_EMAIL_LENGTH = 255

/**
 * The cells of a CSV text (RFC 4180: quoted cells with commas, line breaks and "" inside). The separator is the one
 * of `,` `;` and tab that is most common in the first line: Excel in Switzerland saves with `;`.
 */
export function parseCsv(text: string): string[][] {
  const source = text.replace(/^\uFEFF/, '')
  const firstLine = source.split(/\r\n|\n|\r/, 1)[0]
  const separator = [',', ';', '\t'].reduce((best, s) =>
    firstLine.split(s).length > firstLine.split(best).length ? s : best, ',')

  const rows: string[][] = []
  let row: string[] = []
  let cell = ''
  let quoted = false
  const endCell = () => { row.push(cell); cell = '' }
  const endRow = () => { endCell(); rows.push(row); row = [] }

  for (let i = 0; i < source.length; i++) {
    const c = source[i]
    if (quoted) {
      if (c === '"' && source[i + 1] === '"') { cell += '"'; i++ }
      else if (c === '"') quoted = false
      else cell += c
    } else if (c === '"' && cell === '') quoted = true
    else if (c === separator) endCell()
    else if (c === '\r' || c === '\n') {
      if (c === '\r' && source[i + 1] === '\n') i++
      endRow()
    } else cell += c
  }
  if (cell !== '' || row.length > 0) endRow()
  return rows.filter((r) => r.some((c) => c.trim() !== ''))
}

function roleOf(value: string): Role | null {
  const role = value.trim().toUpperCase()
  return ROLE_VALUES.find((r) => r === role) ?? null
}

/**
 * Reads the invitations of a CSV file: a column `email` and, optionally, a column `role` (STUDENT, STAFF or ADMIN, in
 * any case). With a header row the columns are found by name, in any order; without one the first column is the email
 * and the second the role. Rows without a role get `defaultRole`. Rows that cannot be sent keep a `problem` for the
 * preview: no valid address, an unknown role, or an address that is already in an earlier row that is sent.
 */
export function parseInvitationCsv(text: string, defaultRole: Role): CsvInvitationRow[] {
  const cells = parseCsv(text)
  const header = cells[0]?.map((c) => c.trim().toLowerCase().replace(/[\s_-]/g, ''))
  const hasHeader = header?.some((h) => ['email', 'emailaddress', 'mail'].includes(h)) ?? false
  const emailColumn = hasHeader ? Math.max(0, header!.findIndex((h) => ['email', 'emailaddress', 'mail'].includes(h))) : 0
  const roleColumn = hasHeader ? header!.indexOf('role') : 1

  const seen = new Set<string>()
  return cells.slice(hasHeader ? 1 : 0).map((r, index) => {
    const email = (r[emailColumn] ?? '').trim().toLowerCase()
    const roleText = (r[roleColumn] ?? '').trim()
    const role = roleText === '' ? defaultRole : roleOf(roleText)
    let problem: string | null = null
    if (!EMAIL.test(email) || email.length > MAX_EMAIL_LENGTH) problem = 'The email address is not valid.'
    else if (role === null) problem = `Unknown role "${roleText}". Use STUDENT, STAFF or ADMIN.`
    else if (seen.has(email)) problem = 'This address is in an earlier row.'
    if (problem === null) seen.add(email)
    return { row: index + 1, email, role: role ?? defaultRole, problem }
  })
}
