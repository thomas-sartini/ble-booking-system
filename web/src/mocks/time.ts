import { offsetAt } from '../utils/week'

export { offsetAt }

/** Zone offset on a local date (taken at noon). */
export function zoneOffset(date: string, timeZone: string): string {
  return offsetAt(Date.parse(`${date}T12:00:00Z`), timeZone)
}

/** ISO-8601 text with the zone's offset, like the backend returns: 2026-11-17T09:00:00+01:00 */
export function toZoneIso(ms: number, timeZone: string): string {
  const offset = offsetAt(ms, timeZone)
  const sign = offset.startsWith('-') ? -1 : 1
  const [h, m] = offset.slice(1).split(':').map(Number)
  const local = new Date(ms + sign * (h * 60 + m) * 60_000)
  return `${local.toISOString().slice(0, 19)}${offset}`
}
