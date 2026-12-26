import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { CSRF_HEADER, CSRF_URL } from '../api/client'
import { anonymous, csrfOk, json, me, mockFetch, renderApp } from '../test/helpers'

async function signIn(username = 'tech', password = 'traveler-demo') {
  const user = userEvent.setup()
  await user.type(await screen.findByLabelText('Username'), username)
  await user.type(screen.getByLabelText('Password'), password)
  await user.click(screen.getByRole('button', { name: 'Sign in' }))
}

const path = () => screen.getByTestId('path').textContent

describe('login', () => {
  it.each([
    ['TECHNICIAN', '/station'],
    ['ENGINEER', '/dashboard'],
    ['ADMIN', '/dashboard'],
  ] as const)('sends %s to %s, with the CSRF header on the login call', async (role, home) => {
    const server = mockFetch({
      'GET /api/v1/auth/me': anonymous,
      [`GET ${CSRF_URL}`]: csrfOk,
      'POST /api/v1/auth/login': () => json(200, me(role)),
      'GET /api/v1/stations': () => json(200, []),
    })
    renderApp('/login')

    await signIn()

    await waitFor(() => expect(path()).toBe(home))
    const login = server.callsTo('POST', '/api/v1/auth/login')[0]
    expect(login.headers.get(CSRF_HEADER)).toBe('tok-1')
    expect(await login.json()).toEqual({ username: 'tech', password: 'traveler-demo' })
  })

  it.each([
    [401, 'INVALID_CREDENTIALS', 'Wrong username or password.'],
    [429, 'TOO_MANY_ATTEMPTS', 'Too many failed sign-ins. Try again in 15 minutes.'],
  ])('shows the server message as-is on %i %s', async (status, code, message) => {
    mockFetch({
      'GET /api/v1/auth/me': anonymous,
      [`GET ${CSRF_URL}`]: csrfOk,
      'POST /api/v1/auth/login': () => json(status, { code, message, details: [] }),
    })
    renderApp('/login')

    await signIn()

    expect(await screen.findByRole('alert')).toHaveTextContent(message)
    expect(path()).toBe('/login')
  })

  it('sends a signed-in user away from the login page', async () => {
    mockFetch({ 'GET /api/v1/auth/me': () => json(200, me('ENGINEER')) })
    renderApp('/login')
    await waitFor(() => expect(path()).toBe('/dashboard'))
  })
})

describe('route guards', () => {
  it('sends an anonymous user to /login', async () => {
    mockFetch({ 'GET /api/v1/auth/me': anonymous })
    renderApp('/dashboard')
    await waitFor(() => expect(path()).toBe('/login'))
  })

  it('sends a technician away from the dashboard to their station', async () => {
    mockFetch({ 'GET /api/v1/auth/me': () => json(200, me('TECHNICIAN')), 'GET /api/v1/stations': () => json(200, []) })
    renderApp('/dashboard')
    await waitFor(() => expect(path()).toBe('/station'))
  })

  it('lets an engineer open the station screen', async () => {
    mockFetch({ 'GET /api/v1/auth/me': () => json(200, me('ENGINEER')), 'GET /api/v1/stations': () => json(200, []) })
    renderApp('/station')
    expect(await screen.findByText("Choose this tablet's station")).toBeInTheDocument()
    expect(path()).toBe('/station')
  })

  it('returns to /login when a later call finds the session gone', async () => {
    mockFetch({ 'GET /api/v1/auth/me': () => json(200, me('TECHNICIAN')), 'GET /api/v1/stations': anonymous })
    renderApp('/station')
    await waitFor(() => expect(path()).toBe('/login'))
  })

  it('signs out to /login', async () => {
    const server = mockFetch({
      'GET /api/v1/auth/me': () => json(200, me('ADMIN')),
      [`GET ${CSRF_URL}`]: csrfOk,
      'POST /api/v1/auth/logout': () => json(204),
    })
    renderApp('/dashboard')

    await userEvent.setup().click(await screen.findByRole('button', { name: 'Sign out' }))

    await waitFor(() => expect(path()).toBe('/login'))
    expect(server.callsTo('POST', '/api/v1/auth/logout')[0].headers.get(CSRF_HEADER)).toBe('tok-1')
  })
})
