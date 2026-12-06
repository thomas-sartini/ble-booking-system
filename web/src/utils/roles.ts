import type { Role } from '@/services/types'

export const ROLE_LABEL: Record<Role, string> = { STUDENT: 'Student', STAFF: 'Staff', ADMIN: 'Admin' }
export const ROLE_VALUES: readonly Role[] = ['STUDENT', 'STAFF', 'ADMIN']
