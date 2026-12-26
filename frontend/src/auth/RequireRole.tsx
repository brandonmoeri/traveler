import type { ReactNode } from 'react'
import { Navigate, Outlet } from 'react-router'
import { ErrorMessage } from '../api/ErrorMessage'
import { homeFor, useMe, type Role } from './session'

/** Route guard: no session → /login; a role not in `roles` → that role's home. */
export function RequireRole({ roles, children }: { roles: Role[]; children?: ReactNode }) {
  const me = useMe()
  if (me.isPending) return <p className="loading">Loading…</p>
  if (me.isError) return <ErrorMessage error={me.error} />
  if (!me.data) return <Navigate to="/login" replace />
  if (!me.data.role || !roles.includes(me.data.role)) return <Navigate to={homeFor(me.data.role)} replace />
  return children ?? <Outlet />
}

/** `/`: send the user to their role's home. */
export function RoleHome() {
  const me = useMe()
  if (me.isPending) return <p className="loading">Loading…</p>
  if (me.isError) return <ErrorMessage error={me.error} />
  return <Navigate to={me.data ? homeFor(me.data.role) : '/login'} replace />
}
