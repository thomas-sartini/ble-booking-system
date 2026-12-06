import { apiRequest } from './apiClient'
import type { Device } from './types'

// ble-protocol.md §12.1. Registration (POST /devices) is done by the mobile app, not the web.
export const deviceService = {
  listDevices(signal?: AbortSignal) {
    return apiRequest<Device[]>('/devices', { signal })
  },
  /** Revokes ("blocks") the device. Idempotent: 204 also when it was revoked already. */
  revokeDevice(id: number) {
    return apiRequest<void>(`/devices/${id}`, { method: 'DELETE' })
  },
}
