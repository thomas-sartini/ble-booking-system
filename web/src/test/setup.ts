import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterAll, afterEach, beforeAll, vi } from 'vitest'
import { resetAccounts } from '../mocks/accountStore'
import { resetAdminResources } from '../mocks/adminResourceStore'
import { resetAudit } from '../mocks/auditStore'
import { resetBle } from '../mocks/bleStore'
import { resetBookings } from '../mocks/bookingStore'
import { server } from '../mocks/server'

// jsdom lacks these browser APIs, which Radix (popper, select, dialog) and the shadcn sidebar use.
beforeAll(() => {
  window.matchMedia ??= ((query: string) => ({
    matches: false, media: query, onchange: null,
    addEventListener: () => {}, removeEventListener: () => {}, addListener: () => {}, removeListener: () => {},
    dispatchEvent: () => false,
  })) as unknown as typeof window.matchMedia
  globalThis.ResizeObserver ??= class { observe() {} unobserve() {} disconnect() {} }
  Element.prototype.scrollIntoView ??= () => {}
  Element.prototype.hasPointerCapture ??= () => false
  Element.prototype.releasePointerCapture ??= () => {}
})
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  cleanup()
  vi.useRealTimers()
  resetBookings()
  resetBle()
  resetAudit()
  resetAdminResources()
  resetAccounts()
  server.resetHandlers()
  localStorage.clear()
})
afterAll(() => server.close())
