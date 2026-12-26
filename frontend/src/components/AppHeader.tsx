import type { ReactNode } from 'react'
import { useLogout, useMe } from '../auth/session'

/** The bar at the top of every signed-in screen: title, the signed-in person, and sign-out. */
export function AppHeader({ title, actions }: { title: ReactNode; actions?: ReactNode }) {
  // May briefly be null when the session ends, before the route guard redirects to /login.
  const me = useMe().data
  const logout = useLogout()
  return (
    <header className="app-header">
      <h1>{title}</h1>
      <div className="app-header-right">
        {actions}
        <span className="who">{me?.display_name ?? me?.username}</span>
        <button type="button" onClick={() => logout.mutate()} disabled={logout.isPending}>
          Sign out
        </button>
      </div>
    </header>
  )
}
