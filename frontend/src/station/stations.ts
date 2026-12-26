import { useQuery } from '@tanstack/react-query'
import { api } from '../api/client'
import { unwrap } from '../api/errors'

/** Which station this tablet is at. Kept per device, so it survives sign-out and the next person's sign-in. */
const STATION_KEY = 'traveler.stationId'

export function savedStationId(): string | null {
  return localStorage.getItem(STATION_KEY)
}

export function saveStationId(id: number | string): void {
  localStorage.setItem(STATION_KEY, String(id))
}

export function forgetStation(): void {
  localStorage.removeItem(STATION_KEY)
}

export function useStations() {
  return useQuery({
    queryKey: ['stations'],
    queryFn: () => unwrap(api.GET('/api/v1/stations')),
    staleTime: 5 * 60_000,
  })
}
