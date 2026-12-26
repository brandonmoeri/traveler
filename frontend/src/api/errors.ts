/**
 * The backend's error body: {code, message, details[]}. The message is already written for the screen
 * (a tablet in most cases), so it is shown as-is and never rewritten here.
 */
export interface ApiErrorBody {
  code: string
  message: string
  details?: string[]
}

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly details: string[]

  constructor(status: number, code: string, message: string, details: string[] = []) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.details = details
  }
}

export const NETWORK_MESSAGE = "Can't reach the server. Check the connection and try again."

export function isApiErrorBody(value: unknown): value is ApiErrorBody {
  if (typeof value !== 'object' || value === null) return false
  const v = value as Record<string, unknown>
  return typeof v.code === 'string' && typeof v.message === 'string'
}

/** Builds an ApiError from a failed response's status and (parsed) body. */
export function toApiError(status: number, body: unknown): ApiError {
  if (isApiErrorBody(body)) return new ApiError(status, body.code, body.message, body.details ?? [])
  // No {code, message}: a proxy or gateway answered (backend down or restarting), or something unexpected.
  if (status === 0 || status === 502 || status === 503 || status === 504) {
    return new ApiError(status, 'NETWORK', NETWORK_MESSAGE)
  }
  return new ApiError(status, 'UNEXPECTED', `The server sent an unexpected response (HTTP ${status}).`)
}

interface FetchResult<D> {
  data?: D
  error?: unknown
  response: Response
}

/**
 * Turns an openapi-fetch call into its data, or throws an ApiError.
 * `await unwrap(api.GET('/api/v1/stations'))`
 */
export async function unwrap<D>(call: Promise<FetchResult<D>>): Promise<D> {
  let result: FetchResult<D>
  try {
    result = await call
  } catch (e) {
    if (e instanceof ApiError) throw e
    throw new ApiError(0, 'NETWORK', NETWORK_MESSAGE) // fetch itself failed: offline, DNS, refused
  }
  if (result.response.ok) return result.data as D
  throw toApiError(result.response.status, result.error)
}
