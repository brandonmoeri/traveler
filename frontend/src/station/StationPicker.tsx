import { Navigate, useNavigate } from 'react-router'
import { ErrorMessage } from '../api/ErrorMessage'
import { AppHeader } from '../components/AppHeader'
import { saveStationId, savedStationId, useStations } from './stations'

/** `/station`: pick which station this tablet is at, once; afterwards it opens that station directly. */
export function StationPicker() {
  const navigate = useNavigate()
  const stations = useStations()
  const saved = savedStationId()
  if (saved) return <Navigate to={`/station/${saved}`} replace />

  const choose = (id: number) => {
    saveStationId(id)
    void navigate(`/station/${id}`, { replace: true })
  }

  return (
    <>
      <AppHeader title="Choose this tablet's station" />
      <main className="page">
        {stations.isPending && <p className="loading">Loading stations…</p>}
        <ErrorMessage error={stations.error} />
        <div className="station-grid">
          {stations.data
            ?.filter((s) => s.id != null && s.active !== false)
            .map((s) => (
              <button key={s.id} type="button" className="station-choice" onClick={() => choose(s.id!)}>
                <strong>{s.code}</strong>
                <span>{s.name}</span>
              </button>
            ))}
        </div>
      </main>
    </>
  )
}
