import { useEffect } from 'react'
import { Navigate, useNavigate, useParams } from 'react-router'
import { ErrorMessage } from '../api/ErrorMessage'
import { AppHeader } from '../components/AppHeader'
import { forgetStation, saveStationId, useStations } from './stations'

/** `/station/:stationId`: T1 "Station idle" (design.md §3). Scanning and the queue come in the next PR. */
export function StationScreen() {
  const { stationId } = useParams()
  const navigate = useNavigate()
  const stations = useStations()
  const station = stations.data?.find((s) => String(s.id) === stationId && s.active !== false)

  useEffect(() => {
    if (station?.id != null) saveStationId(station.id)
  }, [station?.id])

  if (stations.isPending) return <p className="loading">Loading…</p>
  if (stations.isError) return <ErrorMessage error={stations.error} />
  if (!station) {
    // Unknown or deactivated station (a stale bookmark or saved choice): pick again.
    forgetStation()
    return <Navigate to="/station" replace />
  }

  const changeStation = () => {
    forgetStation()
    void navigate('/station')
  }

  return (
    <>
      <AppHeader
        title={`${station.code} ${station.name}`}
        actions={
          <button type="button" onClick={changeStation}>
            Change station
          </button>
        }
      />
      <main className="page station-idle">
        <p className="placeholder">Unit scanning and the queue for this station come next.</p>
      </main>
    </>
  )
}
