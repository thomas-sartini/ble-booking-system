import { addDays, startOfDayIso } from './week'

/** Native select styled like the inputs (as on the terminals page): simple to use with keyboard and in tests. */
export const selectClass =
  'h-9 w-full rounded-md border border-input bg-card px-2.5 text-base shadow-xs outline-none focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 aria-invalid:border-destructive md:text-sm dark:bg-input/30'

/**
 * Turns the "From"/"To" date inputs (both inclusive, in the booking zone) into the API range [from, to):
 * `to` becomes midnight after the chosen day. Returns an error text if "From" is after "To".
 */
export function dateRange(from: string, to: string): { from?: string; to?: string } | { error: string } {
  if (from && to && from > to) return { error: '"From" must not be after "To".' }
  return {
    from: from ? startOfDayIso(from) : undefined,
    to: to ? startOfDayIso(addDays(to, 1)) : undefined,
  }
}

