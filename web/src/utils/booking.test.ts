import { describe, expect, it } from 'vitest'
import type { DayAvailability, Slot, SlotStatus, WeeklyWindow } from '../services/types'
import {
  extensionEnds, formatDuration, inOneWindow, isChangeable, MAX_DURATION_MESSAGE, MAX_DURATION_MINUTES,
  NOT_AVAILABLE_MESSAGE, ONE_WINDOW_MESSAGE, pickSlot, priceView,
} from './booking'
import { priceFor } from './price'

const pad = (n: number) => String(n).padStart(2, '0')
const at = (i: number) => `2026-11-17T${pad(8 + Math.floor(i / 2))}:${i % 2 ? '30' : '00'}:00+01:00`

/** 30-minute slots from 08:00; `statuses` overrides single slots by index. */
function makeDay(count: number, statuses: Record<number, SlotStatus> = {}): DayAvailability {
  const slots: Slot[] = Array.from({ length: count }, (_, i) => ({
    start: at(i), end: at(i + 1), status: statuses[i] ?? 'AVAILABLE',
  }))
  return { date: '2026-11-17', slots }
}

describe('pickSlot', () => {
  it('first click selects one slot, second click selects the range', () => {
    const day = makeDay(10)
    const first = pickSlot(null, day, 2, 30)
    expect(first).toEqual({ selection: { date: day.date, anchor: 2, from: 2, to: 2, complete: false } })
    const second = pickSlot(first.selection, day, 5, 30)
    expect(second).toEqual({ selection: { date: day.date, anchor: 2, from: 2, to: 5, complete: true } })
  })

  it('accepts the second click before the first', () => {
    const day = makeDay(10)
    const first = pickSlot(null, day, 5, 30).selection!
    expect(pickSlot(first, day, 2, 30).selection).toMatchObject({ from: 2, to: 5, complete: true })
  })

  it('a click outside a complete range extends it on either side', () => {
    const day = makeDay(10)
    const done = pickSlot(pickSlot(null, day, 3, 30).selection, day, 4, 30).selection!
    const later = pickSlot(done, day, 5, 30).selection!
    expect(later).toMatchObject({ from: 3, to: 5, complete: true })
    expect(pickSlot(later, day, 1, 30).selection).toMatchObject({ from: 1, to: 5, complete: true })
  })

  it('a click inside a complete range starts a new selection there', () => {
    const day = makeDay(10)
    const done = pickSlot(pickSlot(null, day, 1, 30).selection, day, 3, 30).selection!
    expect(pickSlot(done, day, 2, 30).selection).toMatchObject({ from: 2, to: 2, complete: false })
  })

  it('rejects an extension beyond the maximum duration and keeps the range', () => {
    const day = makeDay(10)
    const done = pickSlot(pickSlot(null, day, 0, 60).selection, day, 3, 60).selection!
    expect(pickSlot(done, day, 4, 60)).toEqual({ selection: done, error: MAX_DURATION_MESSAGE })
  })

  it('a click on another day starts a new selection there', () => {
    const day = makeDay(10)
    const other = { ...makeDay(10), date: '2026-11-18' }
    const first = pickSlot(null, day, 1, 30).selection!
    expect(pickSlot(first, other, 4, 30).selection).toMatchObject({ date: '2026-11-18', from: 4, to: 4 })
  })

  it.each<SlotStatus>(['BOOKED', 'BOOKED_BY_ME', 'PAST'])('rejects a range that crosses a %s slot', (status) => {
    const day = makeDay(10, { 4: status })
    const first = pickSlot(null, day, 2, 30).selection!
    const result = pickSlot(first, day, 6, 30)
    expect(result).toEqual({ selection: first, error: NOT_AVAILABLE_MESSAGE })
  })

  it('rejects a range across a gap between windows', () => {
    const day = makeDay(6)
    day.slots[3] = { ...day.slots[3], start: '2026-11-17T13:00:00+01:00', end: '2026-11-17T13:30:00+01:00' }
    const first = pickSlot(null, day, 2, 30).selection!
    expect(pickSlot(first, day, 3, 30)).toMatchObject({ error: NOT_AVAILABLE_MESSAGE })
  })

  it('accepts exactly the maximum duration and rejects one slot more', () => {
    const maxSlots = MAX_DURATION_MINUTES / 30
    const day = makeDay(maxSlots + 2)
    const first = pickSlot(null, day, 0, 30).selection!
    expect(pickSlot(first, day, maxSlots - 1, 30).selection).toMatchObject({ complete: true, to: maxSlots - 1 })
    expect(pickSlot(first, day, maxSlots, 30)).toEqual({ selection: first, error: MAX_DURATION_MESSAGE })
  })

  it('ignores a click on a slot that is not available', () => {
    const day = makeDay(3, { 1: 'BOOKED' })
    expect(pickSlot(null, day, 1, 30)).toEqual({ selection: null, error: NOT_AVAILABLE_MESSAGE })
  })

  it('keeps the backend default of 4 hours (D7) and words the limit it is given', () => {
    expect(MAX_DURATION_MINUTES).toBe(240)
    expect(MAX_DURATION_MESSAGE).toBe('A booking can last at most 4 h.')
  })

  it('uses the configured maximum instead of the default', () => {
    const day = makeDay(10)
    const first = pickSlot(null, day, 0, 30, undefined, 60).selection!
    expect(pickSlot(first, day, 2, 30, undefined, 60)).toEqual({ selection: first, error: 'A booking can last at most 1 h.' })
    expect(pickSlot(first, day, 1, 30, undefined, 60).selection).toMatchObject({ from: 0, to: 1, complete: true })
  })
})

describe('formatDuration', () => {
  it('formats hours and minutes', () => {
    expect(formatDuration(30)).toBe('30 min')
    expect(formatDuration(120)).toBe('2 h')
    expect(formatDuration(90)).toBe('1 h 30 min')
  })
})

describe('priceFor (D11)', () => {
  it('multiplies price per hour by duration', () => {
    expect(priceFor('5.00', 90)).toBe('7.50')
    expect(priceFor('12.50', 120)).toBe('25.00')
    expect(priceFor('0.00', 240)).toBe('0.00')
  })

  it('rounds HALF_UP to 2 decimals', () => {
    expect(priceFor('0.05', 30)).toBe('0.03') // 0.025
    expect(priceFor('0.01', 30)).toBe('0.01') // 0.005
    expect(priceFor('0.01', 29)).toBe('0.00') // 0.00483
    expect(priceFor('2.00', 20)).toBe('0.67') // 0.6666
  })
})

// 2026-11-17 is a Tuesday. Two adjacent windows 08:00-10:00 and 10:00-13:00, as an admin may set them up.
const SPLIT: WeeklyWindow[] = [
  { dayOfWeek: 'TUESDAY', start: '08:00', end: '10:00' },
  { dayOfWeek: 'TUESDAY', start: '10:00', end: '13:00' },
]

describe('inOneWindow', () => {
  it('accepts a range inside one window, also up to its end', () => {
    expect(inOneWindow(SPLIT, at(0), at(4))).toBe(true) // 08:00-10:00
    expect(inOneWindow(SPLIT, at(4), at(6))).toBe(true) // 10:00-11:00
  })

  it('rejects a range across adjacent windows, as the backend does', () => {
    expect(inOneWindow(SPLIT, at(3), at(5))).toBe(false) // 09:30-10:30
  })

  it('rejects another weekday and a range outside every window', () => {
    expect(inOneWindow([{ dayOfWeek: 'MONDAY', start: '08:00', end: '18:00' }], at(0), at(1))).toBe(false)
    expect(inOneWindow(SPLIT, at(8), at(10))).toBe(true) // 12:00-13:00
    expect(inOneWindow(SPLIT, at(8), at(11))).toBe(false) // ends 13:30, after 13:00
  })
})

describe('pickSlot with windows', () => {
  it('rejects a range across two windows and keeps the previous selection', () => {
    const day = makeDay(10)
    const first = pickSlot(null, day, 3, 30, SPLIT).selection!
    expect(pickSlot(first, day, 5, 30, SPLIT)).toEqual({ selection: first, error: ONE_WINDOW_MESSAGE })
    expect(pickSlot(first, day, 1, 30, SPLIT).selection).toMatchObject({ from: 1, to: 3, complete: true })
  })
})

describe('extensionEnds', () => {
  const START = at(2) // 09:00
  const END = at(4) // 10:00

  it('offers the end of every free slot that follows the current end without a gap', () => {
    expect(extensionEnds(makeDay(10), START, END)).toEqual([at(5), at(6), at(7), at(8), at(9), at(10)])
  })

  it('stops at the end of the window that contains the start', () => {
    expect(extensionEnds(makeDay(10), at(0), at(2), SPLIT)).toEqual([at(3), at(4)]) // no end after 10:00
  })

  it('stops at the first slot that is not available', () => {
    expect(extensionEnds(makeDay(10, { 6: 'BOOKED' }), START, END)).toEqual([at(5), at(6)])
    expect(extensionEnds(makeDay(10, { 4: 'BOOKED_BY_ME' }), START, END)).toEqual([])
  })

  it('stops at the end of the day grid and keeps the whole booking within the maximum duration', () => {
    expect(extensionEnds(makeDay(6), START, END)).toEqual([at(5), at(6)])
    const ends = extensionEnds(makeDay(30), START, END)
    expect(ends.at(-1)).toBe(at(2 + MAX_DURATION_MINUTES / 30))
  })

  it('offers nothing without availability or when the next slot is not adjacent', () => {
    expect(extensionEnds(undefined, START, END)).toEqual([])
    const gap = makeDay(10)
    gap.slots.splice(4, 1) // no slot starts at the current end
    expect(extensionEnds(gap, START, END)).toEqual([])
  })
})

describe('isChangeable', () => {
  const start = '2026-11-17T10:00:00+01:00'
  const cutoff = Date.parse(start) - 10 * 60_000

  it('is true for BOOKED strictly before start − 10 min', () => {
    expect(isChangeable({ status: 'BOOKED', start }, cutoff - 1)).toBe(true)
    expect(isChangeable({ status: 'BOOKED', start }, cutoff)).toBe(false)
    expect(isChangeable({ status: 'BOOKED', start }, Date.parse(start) + 1)).toBe(false)
  })

  it('is false for every other status', () => {
    for (const status of ['CHECKED_IN', 'COMPLETED', 'CANCELLED', 'NO_SHOW']) {
      expect(isChangeable({ status, start }, cutoff - 1)).toBe(false)
    }
  })
})

describe('priceView', () => {
  it('shows the invoice total once invoiced, also for a no-show', () => {
    expect(priceView({ status: 'NO_SHOW', price: '10.00' }, { id: 7, finalPrice: '5.00' }))
      .toEqual({ amount: '5.00', label: 'Invoiced', invoiceId: 7 })
  })

  it('bills nothing for a cancelled booking and shows the booked price otherwise', () => {
    expect(priceView({ status: 'CANCELLED', price: '10.00' })).toEqual({ amount: null, label: 'Not billed' })
    expect(priceView({ status: 'BOOKED', price: '10.00' })).toEqual({ amount: '10.00', label: 'Booked price' })
  })
})
