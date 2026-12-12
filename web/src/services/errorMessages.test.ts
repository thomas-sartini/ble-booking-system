import { describe, expect, it } from 'vitest'
import { ApiError } from './apiClient'
import { GENERIC_ERROR_MESSAGE, messageForError } from './errorMessages'

describe('messageForError', () => {
  it.each([
    ['BOOKING_OVERLAP', 'Someone just booked this time. Please choose another slot.'],
    ['OUTSIDE_AVAILABILITY', 'This time is not bookable for you.'],
    ['INVALID_STATUS', 'This booking can no longer be cancelled.'],
    ['CHANGE_WINDOW_CLOSED', 'The check-in window has opened, the booking can no longer be changed.'],
    ['NOT_FOUND', 'This resource or booking is not available.'],
    ['FORBIDDEN', 'Your account is not active. Please contact an administrator.'],
    ['DEVICE_EXISTS', 'This device key is already registered to another account.'],
    ['DEVICE_REVOKED', 'This device has been blocked. Register it again in the app.'],
    ['BOOKING_NOT_ACTIVE', 'This booking is not active.'],
    ['OUTSIDE_CHECKIN_WINDOW', 'Check-in is only possible from 10 minutes before the start until 10 minutes before the end.'],
    ['NO_TERMINAL', 'This resource has no active terminal.'],
    ['TERMINAL_EXISTS', 'This resource already has a terminal. Remove the old terminal first.'],
    ['TOO_MANY_REQUESTS', 'Too many requests. Please wait a moment and try again.'],
  ])('%s', (code, message) => {
    expect(messageForError(new ApiError(409, code, 'ignored detail text'))).toBe(message)
  })

  it('VALIDATION_ERROR shows the detail', () => {
    expect(messageForError(new ApiError(400, 'VALIDATION_ERROR', 'from must not be after to.'))).toBe(
      'from must not be after to.',
    )
  })

  it('a page can word a code for its own context', () => {
    const err = new ApiError(404, 'NOT_FOUND', null)
    expect(messageForError(err, { NOT_FOUND: 'This terminal no longer exists.' })).toBe('This terminal no longer exists.')
    expect(messageForError(new ApiError(409, 'TERMINAL_EXISTS', null), { NOT_FOUND: 'x' })).toBe(
      'This resource already has a terminal. Remove the old terminal first.',
    )
  })

  it('VALIDATION_ERROR without detail falls back', () => {
    expect(messageForError(new ApiError(400, 'VALIDATION_ERROR', null))).toBe(GENERIC_ERROR_MESSAGE)
  })

  it('other codes, network errors and non-API errors use the generic message', () => {
    expect(messageForError(new ApiError(500, 'UNKNOWN', 'NOT_FOUND'))).toBe(GENERIC_ERROR_MESSAGE)
    expect(messageForError(new ApiError(0, 'NETWORK_ERROR', null))).toBe(GENERIC_ERROR_MESSAGE)
    expect(messageForError(new Error('x'))).toBe(GENERIC_ERROR_MESSAGE)
    expect(GENERIC_ERROR_MESSAGE).toBe('Something went wrong. Please try again.')
  })
})
