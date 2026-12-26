import { ApiError, NETWORK_MESSAGE } from './errors'

/** Shows a server error as the server wrote it: the message, then any details. */
export function ErrorMessage({ error }: { error: unknown }) {
  if (!error) return null
  const message = error instanceof Error ? error.message : NETWORK_MESSAGE
  const details = error instanceof ApiError ? error.details : []
  return (
    <div className="error" role="alert">
      <p>{message}</p>
      {details.length > 0 && (
        <ul>
          {details.map((d) => (
            <li key={d}>{d}</li>
          ))}
        </ul>
      )}
    </div>
  )
}
