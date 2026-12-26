import { describe, expect, it, vi } from 'vitest'
import { json, mockFetch } from '../test/helpers'
import { api } from './client'
import { ApiError, NETWORK_MESSAGE, unwrap } from './errors'

describe('unwrap', () => {
  it('returns the data of a successful call', async () => {
    mockFetch({ 'GET /api/v1/stations': () => json(200, [{ id: 6, code: 'STN-06' }]) })
    await expect(unwrap(api.GET('/api/v1/stations'))).resolves.toEqual([{ id: 6, code: 'STN-06' }])
  })

  it('throws the server error as written, details included', async () => {
    const body = {
      code: 'WRONG_STATION',
      message: 'This unit belongs at STN-06 Harness Install',
      details: ['SAT-000142'],
    }
    mockFetch({ 'GET /api/v1/stations': () => json(409, body) })

    const error = await unwrap(api.GET('/api/v1/stations')).catch((e: unknown) => e)

    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({ status: 409, ...body })
  })

  it('maps a gateway error without a JSON body to NETWORK', async () => {
    mockFetch({ 'GET /api/v1/stations': () => new Response('Bad Gateway', { status: 502 }) })
    await expect(unwrap(api.GET('/api/v1/stations'))).rejects.toMatchObject({ code: 'NETWORK', message: NETWORK_MESSAGE })
  })

  it('maps a failed fetch to NETWORK', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    await expect(unwrap(api.GET('/api/v1/stations'))).rejects.toMatchObject({ status: 0, code: 'NETWORK' })
  })

  it('maps any other unexpected body to UNEXPECTED with the status', async () => {
    mockFetch({ 'GET /api/v1/stations': () => json(500, { error: 'boom' }) })
    await expect(unwrap(api.GET('/api/v1/stations'))).rejects.toMatchObject({
      code: 'UNEXPECTED',
      message: 'The server sent an unexpected response (HTTP 500).',
    })
  })
})
