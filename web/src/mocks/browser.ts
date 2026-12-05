import { setupWorker } from 'msw/browser'
import { seedDemoBle } from './bleStore'
import { seedDemoBookings } from './bookingStore'
import { handlers } from './handlers'

export const worker = setupWorker(...handlers)

seedDemoBookings()
seedDemoBle()
