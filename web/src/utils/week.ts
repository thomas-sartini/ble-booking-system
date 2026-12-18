// Pure date helpers on "yyyy-MM-dd" strings. They use UTC arithmetic internally,
// so the browser time zone never shifts a calendar date.

function parse(date: string): Date {
  const [y, m, d] = date.split('-').map(Number)
  return new Date(Date.UTC(y, m - 1, d))
}

export function formatDate(d: Date): string {
  return d.toISOString().slice(0, 10)
}

export function addDays(date: string, days: number): string {
  const d = parse(date)
  d.setUTCDate(d.getUTCDate() + days)
  return formatDate(d)
}

/** Monday of the week containing `date` (weeks run Monday to Sunday). */
export function mondayOf(date: string): string {
  const offset = (parse(date).getUTCDay() + 6) % 7
  return addDays(date, -offset)
}

/** Today's calendar date in the given IANA zone, as yyyy-MM-dd. */
export function todayIn(timeZone: string, now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now)
}

export function weekDayLabel(date: string): string {
  return new Intl.DateTimeFormat('en-GB', { weekday: 'short', timeZone: 'UTC' }).format(parse(date))
}

export function shortDateLabel(date: string): string {
  return new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', timeZone: 'UTC' }).format(parse(date))
}

/** "HH:mm" taken from the ISO text, so the resource's local time is shown regardless of browser zone. */
export function isoTime(iso: string): string {
  return iso.slice(11, 16)
}

/** "Tue, 17 Nov 2026" */
export function longDateLabel(date: string): string {
  return new Intl.DateTimeFormat('en-GB', {
    weekday: 'short', day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC',
  }).format(parse(date))
}

/**
 * An instant (e.g. "2026-11-26T13:00:00Z" or with offset) as date and time in the given zone:
 * "Thu, 26 Nov 2026, 14:00". Used for device, terminal and receipt times, which the API sends in UTC.
 */
export function formatInstant(iso: string, timeZone = 'Europe/Zurich'): string {
  const d = new Date(iso)
  if (isNaN(d.getTime())) return iso
  const date = new Intl.DateTimeFormat('en-GB', {
    weekday: 'short', day: 'numeric', month: 'short', year: 'numeric', timeZone,
  }).format(d)
  const time = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone }).format(d)
  return `${date}, ${time}`
}

/** "HH:mm" of an instant in the zone, DST aware (adding minutes to a wall-clock time is not, on the night of a switch). */
export function timeIn(ms: number, timeZone: string): string {
  return new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZone }).format(new Date(ms))
}

/** UTC offset ("+01:00") of the zone at the given instant, DST aware. */
export function offsetAt(ms: number, timeZone: string): string {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone, timeZoneName: 'longOffset' }).formatToParts(new Date(ms))
  const name = parts.find((p) => p.type === 'timeZoneName')?.value ?? 'GMT'
  return name === 'GMT' ? '+00:00' : name.replace('GMT', '')
}

/** Local midnight of a "yyyy-MM-dd" date in the zone, as ISO-8601 with offset: 2026-11-17T00:00:00+01:00 */
export function startOfDayIso(date: string, timeZone = 'Europe/Zurich'): string {
  return `${date}T00:00:00${offsetAt(Date.parse(`${date}T00:00:00Z`), timeZone)}`
}
