import { AppHeader } from '../components/AppHeader'

/** `/dashboard`: E1 line dashboard (design.md §3) lands here in a later PR. */
export function DashboardPage() {
  return (
    <>
      <AppHeader title="Line dashboard" />
      <main className="page">
        <p className="placeholder">The line dashboard comes next.</p>
      </main>
    </>
  )
}
