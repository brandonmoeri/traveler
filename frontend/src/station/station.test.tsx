import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { json, me, mockFetch, renderApp } from '../test/helpers'

const stations = [
  { id: 6, code: 'STN-06', name: 'Harness Install', kind: 'ASSEMBLY', active: true },
  { id: 9, code: 'STN-09', name: 'TVAC', kind: 'TEST', active: true },
  { id: 12, code: 'STN-12', name: 'Retired bench', kind: 'TEST', active: false },
]

const path = () => screen.getByTestId('path').textContent

function technicianWithStations() {
  mockFetch({ 'GET /api/v1/auth/me': () => json(200, me('TECHNICIAN')), 'GET /api/v1/stations': () => json(200, stations) })
}

describe('station picker', () => {
  it('lists active stations and remembers the choice on this device', async () => {
    technicianWithStations()
    const { unmount } = renderApp('/station')

    await userEvent.setup().click(await screen.findByRole('button', { name: /STN-06/ }))

    await waitFor(() => expect(path()).toBe('/station/6'))
    expect(await screen.findByRole('heading', { name: 'STN-06 Harness Install' })).toBeInTheDocument()
    expect(localStorage.getItem('traveler.stationId')).toBe('6')
    unmount()

    // Next visit (a reload, or the next person's sign-in) goes straight to the saved station.
    renderApp('/station')
    await waitFor(() => expect(path()).toBe('/station/6'))
  })

  it('does not offer inactive stations', async () => {
    technicianWithStations()
    renderApp('/station')
    expect(await screen.findByRole('button', { name: /STN-09/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /STN-12/ })).not.toBeInTheDocument()
  })

  it('forgets a saved station that no longer exists and asks again', async () => {
    localStorage.setItem('traveler.stationId', '99')
    technicianWithStations()
    renderApp('/station')

    expect(await screen.findByRole('button', { name: /STN-06/ })).toBeInTheDocument()
    expect(path()).toBe('/station')
    expect(localStorage.getItem('traveler.stationId')).toBeNull()
  })

  it('"Change station" clears the choice', async () => {
    localStorage.setItem('traveler.stationId', '6')
    technicianWithStations()
    renderApp('/station/6')

    await userEvent.setup().click(await screen.findByRole('button', { name: 'Change station' }))

    expect(await screen.findByText("Choose this tablet's station")).toBeInTheDocument()
    expect(localStorage.getItem('traveler.stationId')).toBeNull()
  })
})
