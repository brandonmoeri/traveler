import { QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'
import { vi } from 'vitest'
import { App } from '../App'
import { createQueryClient } from '../queryClient'

type Handler = (req: Request) => Response | Promise<Response>

export function json(status: number, body?: unknown): Response {
  if (body === undefined) return new Response(null, { status })
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

export const csrfOk: Handler = () => json(200, { header_name: 'X-XSRF-TOKEN', token: 'tok-1' })

export function me(role: 'TECHNICIAN' | 'ENGINEER' | 'ADMIN') {
  return { id: 1, username: role.toLowerCase(), display_name: `Test ${role.toLowerCase()}`, role }
}

export const anonymous: Handler = () => json(401, { code: 'UNAUTHENTICATED', message: 'Sign in first.', details: [] })

/**
 * Replaces fetch with a router keyed "METHOD /path". Every request is recorded (cloned, so bodies can be read).
 * Unmatched requests get a 404 so a missing mock fails loudly.
 */
export function mockFetch(routes: Record<string, Handler>) {
  const calls: Request[] = []
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const req = input instanceof Request ? input : new Request(input, init)
    calls.push(req.clone())
    const key = `${req.method} ${new URL(req.url).pathname}`
    const handler = routes[key]
    return handler ? handler(req) : json(404, { code: 'NO_MOCK', message: `No mock for ${key}` })
  })
  vi.stubGlobal('fetch', fn)
  const callsTo = (method: string, path: string) =>
    calls.filter((r) => r.method === method && new URL(r.url).pathname === path)
  return { calls, callsTo }
}

function LocationProbe() {
  return <output data-testid="path">{useLocation().pathname}</output>
}

/** Renders the whole app at `path`, with a fresh query cache. */
export function renderApp(path: string) {
  return render(
    <QueryClientProvider client={createQueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <App />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}
