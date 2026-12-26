import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query'
import { meKey } from './auth/session'
import { ApiError } from './api/errors'

/** Client errors (4xx) won't change on retry; only network and 5xx failures are retried. */
function shouldRetry(failureCount: number, error: unknown): boolean {
  if (error instanceof ApiError && error.status >= 400 && error.status < 500) return false
  return failureCount < 2
}

export function createQueryClient(): QueryClient {
  // A 401 on any call means the session ended (expired, or signed out elsewhere): forget the user, and
  // the route guards send the screen to /login.
  const onError = (error: unknown) => {
    if (error instanceof ApiError && error.status === 401 && error.code === 'UNAUTHENTICATED') {
      client.setQueryData(meKey, null)
    }
  }
  const client: QueryClient = new QueryClient({
    queryCache: new QueryCache({ onError }),
    mutationCache: new MutationCache({ onError }),
    defaultOptions: {
      queries: { retry: shouldRetry, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  })
  return client
}
