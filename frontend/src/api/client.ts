import createClient from 'openapi-fetch'
import { ApiError, toApiError } from './errors'
import type { paths } from './schema'

/**
 * CSRF (decisions.md §6): every write, login included, sends the XSRF-TOKEN cookie's value in the
 * X-XSRF-TOKEN header. GET /auth/csrf sets that cookie; it is called once and shared by concurrent writes.
 */
export const CSRF_URL = '/api/v1/auth/csrf'
export const CSRF_HEADER = 'X-XSRF-TOKEN'
const CSRF_COOKIE = 'XSRF-TOKEN'
const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS'])

let tokenPromise: Promise<string> | null = null

function readCookie(name: string): string | null {
  for (const part of document.cookie.split(';')) {
    const [key, ...rest] = part.trim().split('=')
    if (key === name) return decodeURIComponent(rest.join('='))
  }
  return null
}

async function fetchToken(): Promise<string> {
  let res: Response
  try {
    res = await fetch(new URL(CSRF_URL, window.location.origin), {
      credentials: 'same-origin',
      headers: { Accept: 'application/json' },
    })
  } catch {
    throw toApiError(0, null)
  }
  const body: unknown = await res.json().catch(() => null)
  if (!res.ok) throw toApiError(res.status, body)
  // The server compares the header with the cookie, so the cookie is the source of truth.
  const token = readCookie(CSRF_COOKIE) ?? (body as { token?: string } | null)?.token
  if (!token) throw new ApiError(res.status, 'CSRF_UNAVAILABLE', 'Could not start a secure session. Reload the page.')
  return token
}

/** The token for the next write. `refresh` asks the server for a new one. */
export function csrfToken(refresh = false): Promise<string> {
  if (!refresh) {
    const cookie = readCookie(CSRF_COOKIE)
    if (cookie) return Promise.resolve(cookie)
  }
  if (refresh || !tokenPromise) {
    tokenPromise = fetchToken().catch((e: unknown) => {
      tokenPromise = null
      throw e
    })
  }
  return tokenPromise
}

/** For tests: forget the memoized token. */
export function resetCsrf(): void {
  tokenPromise = null
}

/**
 * fetch for openapi-fetch: adds the CSRF header to writes. A write refused with 403 FORBIDDEN is retried once
 * with a fresh token. The same code also means "wrong role"; that retry is refused again, with no side effects.
 */
export async function csrfFetch(request: Request): Promise<Response> {
  if (SAFE_METHODS.has(request.method)) return fetch(request)
  const retry = request.clone()
  request.headers.set(CSRF_HEADER, await csrfToken())
  const res = await fetch(request)
  if (res.status !== 403) return res
  const body: unknown = await res.clone().json().catch(() => null)
  if ((body as { code?: string } | null)?.code !== 'FORBIDDEN') return res
  retry.headers.set(CSRF_HEADER, await csrfToken(true))
  return fetch(retry)
}

/** Typed client for the backend; paths and bodies come from the OpenAPI spec (src/api/schema.d.ts). */
export const api = createClient<paths>({
  baseUrl: window.location.origin,
  credentials: 'same-origin',
  fetch: csrfFetch,
})
