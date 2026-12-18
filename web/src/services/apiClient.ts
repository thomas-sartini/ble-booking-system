import { tokenStore } from './tokenStore'

export const API_BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080'

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly detail: string | null

  constructor(status: number, code: string, detail: string | null) {
    super(detail ?? code)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.detail = detail
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  query?: Record<string, string | number | undefined | null>
  body?: unknown
  signal?: AbortSignal
}

function buildUrl(path: string, query?: RequestOptions['query']): string {
  const url = new URL(path, API_BASE_URL)
  for (const [key, value] of Object.entries(query ?? {})) {
    if (value !== undefined && value !== null && value !== '') {
      url.searchParams.set(key, String(value))
    }
  }
  return url.toString()
}

async function toApiError(response: Response): Promise<ApiError> {
  try {
    const problem = await response.json()
    const code = typeof problem?.code === 'string' ? problem.code : response.status === 401 ? 'UNAUTHORIZED' : 'UNKNOWN'
    const detail = typeof problem?.detail === 'string' ? problem.detail : null
    return new ApiError(response.status, code, detail)
  } catch {
    return new ApiError(response.status, response.status === 401 ? 'UNAUTHORIZED' : 'UNKNOWN', null)
  }
}

async function send(path: string, options: RequestOptions, withAuth: boolean, accept = 'application/json'): Promise<Response> {
  const headers: Record<string, string> = { Accept: accept }
  if (options.body !== undefined) headers['Content-Type'] = 'application/json'
  const token = tokenStore.getAccessToken()
  if (withAuth && token) headers.Authorization = `Bearer ${token}`
  try {
    return await fetch(buildUrl(path, options.query), {
      method: options.method ?? 'GET',
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: options.signal,
    })
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') throw err
    throw new ApiError(0, 'NETWORK_ERROR', null)
  }
}

/** Name of the Web Lock that serialises token refreshes across all tabs of this origin. */
export const REFRESH_LOCK = 'ble-booking-auth-refresh'

/**
 * Runs `fn` while holding the cross-tab refresh lock. The tokens live in localStorage, which all tabs share, and the
 * backend rotates the refresh token on every use: two tabs refreshing with the same token would make the second one
 * look like a stolen token, and the backend then revokes every session of the user. Without the Web Locks API (old
 * browsers, tests) `fn` runs directly; the token check in {@link refreshSession} still covers the common case.
 */
function withRefreshLock(fn: () => Promise<void>): Promise<void> {
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined
  return locks ? locks.request(REFRESH_LOCK, fn) : fn()
}

// One refresh at a time: parallel 401s in this tab await the same promise, other tabs wait for the lock.
let refreshInFlight: Promise<void> | null = null

/** @param rejectedToken the access token the backend answered with 401 */
function refreshSession(rejectedToken: string | null): Promise<void> {
  if (!refreshInFlight) {
    refreshInFlight = withRefreshLock(async () => {
      // Another tab refreshed while this one waited: use its new tokens instead of sending the rotated refresh token.
      const current = tokenStore.getAccessToken()
      if (current && current !== rejectedToken) return
      const refreshToken = tokenStore.getRefreshToken()
      if (!refreshToken) throw new ApiError(401, 'UNAUTHORIZED', null)
      const response = await send('/auth/refresh', { method: 'POST', body: { refreshToken } }, false)
      if (!response.ok) throw await toApiError(response)
      const data = await response.json()
      tokenStore.setTokens(data.accessToken, data.refreshToken)
    }).finally(() => {
      refreshInFlight = null
    })
  }
  return refreshInFlight
}

/**
 * Refreshes after a 401. Only a rejected refresh (401/400: token invalid, expired or revoked) ends the session; a
 * network error or server error is passed on and the user stays logged in, so the next request can try again.
 */
async function refreshOrExpire(rejectedToken: string | null): Promise<void> {
  try {
    await refreshSession(rejectedToken)
  } catch (err) {
    if (err instanceof ApiError && (err.status === 0 || err.status >= 500)) throw err
    tokenStore.clear()
    tokenStore.notifySessionExpired()
    throw new ApiError(401, 'UNAUTHORIZED', null)
  }
}

async function parse<T>(response: Response): Promise<T> {
  if (response.status === 204) return undefined as T
  const text = await response.text()
  return (text ? JSON.parse(text) : undefined) as T
}

/** Calls the backend with the bearer token. Refreshes once on 401 and replays the request. */
export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  // Calls that work without a login (the token in the path is the credential): no bearer token, no refresh.
  const isAuthCall = path.startsWith('/auth/') || path.startsWith('/invitations/')
  const usedToken = tokenStore.getAccessToken()
  let response = await send(path, options, !isAuthCall)

  if (response.status === 401 && !isAuthCall) {
    await refreshOrExpire(usedToken)
    response = await send(path, options, true)
  }

  if (!response.ok) throw await toApiError(response)
  return parse<T>(response)
}

/** Authenticated binary response (for example an invoice PDF); uses the same one-time token refresh as JSON calls. */
export async function apiBlobRequest(path: string, options: Omit<RequestOptions, 'body'> = {}): Promise<Blob> {
  const usedToken = tokenStore.getAccessToken()
  let response = await send(path, options, true, 'application/pdf')
  if (response.status === 401) {
    await refreshOrExpire(usedToken)
    response = await send(path, options, true, 'application/pdf')
  }
  if (!response.ok) throw await toApiError(response)
  return response.blob()
}
