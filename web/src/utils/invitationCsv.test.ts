import { describe, expect, it } from 'vitest'
import { CSV_TEMPLATE, parseCsv, parseInvitationCsv } from './invitationCsv'

describe('parseCsv', () => {
  it('reads commas, semicolons and tabs, found from the first line', () => {
    expect(parseCsv('a,b\nc,d')).toEqual([['a', 'b'], ['c', 'd']])
    expect(parseCsv('a;b\nc;d')).toEqual([['a', 'b'], ['c', 'd']])
    expect(parseCsv('a\tb\nc\td')).toEqual([['a', 'b'], ['c', 'd']])
  })

  it('handles quotes, escaped quotes and line breaks inside a cell', () => {
    expect(parseCsv('a,"b, c","say ""hi""","line\nbreak"')).toEqual([['a', 'b, c', 'say "hi"', 'line\nbreak']])
  })

  it('accepts Windows and old Mac line breaks, a BOM and a missing final line break', () => {
    expect(parseCsv('\uFEFFa,b\r\nc,d\re,f')).toEqual([['a', 'b'], ['c', 'd'], ['e', 'f']])
  })

  it('skips empty lines and lines with only separators', () => {
    expect(parseCsv('a,b\n\n , \n\nc,d\n')).toEqual([['a', 'b'], ['c', 'd']])
  })

  it('returns nothing for an empty file', () => {
    expect(parseCsv('')).toEqual([])
    expect(parseCsv('\n\n')).toEqual([])
  })
})

describe('parseInvitationCsv', () => {
  it('reads the template', () => {
    expect(parseInvitationCsv(CSV_TEMPLATE, 'STUDENT')).toEqual([
      { row: 1, email: 'anna.muster@example.com', role: 'STUDENT', problem: null },
      { row: 2, email: 'ben.beispiel@example.com', role: 'STAFF', problem: null },
    ])
  })

  it('finds the columns by their header, in any order and spelling', () => {
    const rows = parseInvitationCsv('Role;E-Mail Address\nstaff;A@Example.com', 'STUDENT')
    expect(rows).toEqual([{ row: 1, email: 'a@example.com', role: 'STAFF', problem: null }])
  })

  it('works without a header: email, then role', () => {
    expect(parseInvitationCsv('a@example.com,admin\nb@example.com', 'STAFF')).toEqual([
      { row: 1, email: 'a@example.com', role: 'ADMIN', problem: null },
      { row: 2, email: 'b@example.com', role: 'STAFF', problem: null },
    ])
  })

  it('gives rows without a role the default role, also if the file has no role column', () => {
    const rows = parseInvitationCsv('email\na@example.com\nb@example.com', 'STAFF')
    expect(rows.map((r) => r.role)).toEqual(['STAFF', 'STAFF'])
  })

  it('trims cells and lower-cases addresses', () => {
    expect(parseInvitationCsv(' Ann@Example.COM , student ', 'STAFF')[0]).toMatchObject({
      email: 'ann@example.com', role: 'STUDENT', problem: null,
    })
  })

  it('marks invalid addresses, unknown roles and repeated addresses, and keeps the rows', () => {
    const rows = parseInvitationCsv(
      ['email,role', 'ok@example.com,STUDENT', 'no-at-sign,STUDENT', 'a@b,STUDENT', 'x@example.com,WIZARD',
        'OK@example.com,STAFF', `${'x'.repeat(250)}@example.com,STUDENT`].join('\n'),
      'STUDENT',
    )
    expect(rows.map((r) => r.problem)).toEqual([
      null,
      'The email address is not valid.',
      'The email address is not valid.',
      'Unknown role "WIZARD". Use STUDENT, STAFF or ADMIN.',
      'This address is in an earlier row.',
      'The email address is not valid.',
    ])
    expect(rows.map((r) => r.row)).toEqual([1, 2, 3, 4, 5, 6])
  })

  it('only counts a row that is sent as the earlier row of a repeated address', () => {
    const rows = parseInvitationCsv('a@example.com,WIZARD\na@example.com,STUDENT', 'STUDENT')
    expect(rows.map((r) => r.problem)).toEqual(['Unknown role "WIZARD". Use STUDENT, STAFF or ADMIN.', null])
  })

  it('returns no rows for an empty file or a file with only a header', () => {
    expect(parseInvitationCsv('', 'STUDENT')).toEqual([])
    expect(parseInvitationCsv('email,role', 'STUDENT')).toEqual([])
  })
})
