import { apiRequest } from './apiClient'
import type { Booking, BookingScope, CreateBookingRequest, WalkInOptions } from './types'

// Typed for docs/specs/api/rest-api.md. Used from step 2 (create) and step 3 (list/cancel).
export const bookingService = {
  createBooking(request: CreateBookingRequest) {
    return apiRequest<Booking>('/bookings', { method: 'POST', body: request })
  },
  listBookings(scope: BookingScope = 'all', signal?: AbortSignal) {
    return apiRequest<Booking[]>('/bookings', { query: { scope }, signal })
  },
  getBooking(id: number | string, signal?: AbortSignal) {
    return apiRequest<Booking>(`/bookings/${id}`, { signal })
  },
  /** #222: moves the end to a later time; start and id stay the same. Answers the updated booking. */
  extendBooking(id: number | string, end: string) {
    return apiRequest<Booking>(`/bookings/${id}`, { method: 'PATCH', body: { end } })
  },
  cancelBooking(id: number | string) {
    return apiRequest<void>(`/bookings/${id}`, { method: 'DELETE' })
  },
  /** FR-03.05: what a walk-in on the resource would look like right now. */
  getWalkInOptions(resourceId: number | string, signal?: AbortSignal) {
    return apiRequest<WalkInOptions>(`/resources/${resourceId}/walk-in`, { signal })
  },
  /** FR-03.05: a normal booking from now (rounded down to the minute). */
  walkIn(resourceId: number | string, durationMinutes: number) {
    return apiRequest<Booking>(`/resources/${resourceId}/walk-in`, { method: 'POST', body: { durationMinutes } })
  },
}
