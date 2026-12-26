import { describe, expect, it } from 'vitest'
import { csrfOk, json, mockFetch } from '../test/helpers'
import { api, CSRF_HEADER, CSRF_URL } from './client'
import { ApiError, unwrap } from './errors'

const noContent = () => json(204)

describe('CSRF', () => {
  it('fetches the token once for concurrent writes and sends it on writes only', async () => {
    const server = mockFetch({
      [`GET ${CSRF_URL}`]: csrfOk,
      'POST /api/v1/auth/logout': noContent,
      'GET /api/v1/stations': () => json(200, []),
    })

    await Promise.all([unwrap(api.POST('/api/v1/auth/logout')), unwrap(api.POST('/api/v1/auth/logout'))])
    await unwrap(api.GET('/api/v1/stations'))

    expect(server.callsTo('GET', CSRF_URL)).toHaveLength(1)
    const posts = server.callsTo('POST', '/api/v1/auth/logout')
    expect(posts.map((r) => r.headers.get(CSRF_HEADER))).toEqual(['tok-1', 'tok-1'])
    expect(server.callsTo('GET', '/api/v1/stations')[0].headers.get(CSRF_HEADER)).toBeNull()
  })

  it('uses the XSRF-TOKEN cookie when it is already set', async () => {
    document.cookie = 'XSRF-TOKEN=from-cookie; path=/'
    const server = mockFetch({ 'POST /api/v1/auth/logout': noContent })

    await unwrap(api.POST('/api/v1/auth/logout'))

    expect(server.callsTo('GET', CSRF_URL)).toHaveLength(0)
    expect(server.calls[0].headers.get(CSRF_HEADER)).toBe('from-cookie')
  })

  it('retries a write refused with 403 FORBIDDEN once, with a fresh token and the same body', async () => {
    let tokens = 0
    let posts = 0
    const server = mockFetch({
      [`GET ${CSRF_URL}`]: () => json(200, { header_name: CSRF_HEADER, token: `tok-${++tokens}` }),
      'POST /api/v1/auth/login': () =>
        ++posts === 1
          ? json(403, { code: 'FORBIDDEN', message: 'Request refused (missing or invalid CSRF token).', details: [] })
          : json(200, { id: 1, username: 'tech', role: 'TECHNICIAN' }),
    })

    const me = await unwrap(api.POST('/api/v1/auth/login', { body: { username: 'tech', password: 'pw' } }))

    expect(me.username).toBe('tech')
    const sent = server.callsTo('POST', '/api/v1/auth/login')
    expect(sent.map((r) => r.headers.get(CSRF_HEADER))).toEqual(['tok-1', 'tok-2'])
    expect(await sent[1].json()).toEqual({ username: 'tech', password: 'pw' })
  })

  it('gives up after one retry and surfaces the server message (wrong role)', async () => {
    const refusal = { code: 'FORBIDDEN', message: 'This needs the ENGINEER role.', details: [] }
    const server = mockFetch({
      [`GET ${CSRF_URL}`]: csrfOk,
      'POST /api/v1/auth/logout': () => json(403, refusal),
    })

    const error = await unwrap(api.POST('/api/v1/auth/logout')).catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 403, code: 'FORBIDDEN', message: 'This needs the ENGINEER role.' })
    expect(server.callsTo('POST', '/api/v1/auth/logout')).toHaveLength(2)
  })
})
