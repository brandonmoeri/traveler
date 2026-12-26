import { Navigate, Route, Routes } from 'react-router'
import { LoginPage } from './auth/LoginPage'
import { RequireRole, RoleHome } from './auth/RequireRole'
import { DashboardPage } from './dashboard/DashboardPage'
import { StationPicker } from './station/StationPicker'
import { StationScreen } from './station/StationScreen'

export function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/" element={<RoleHome />} />
      <Route element={<RequireRole roles={['TECHNICIAN', 'ENGINEER']} />}>
        <Route path="/station" element={<StationPicker />} />
        <Route path="/station/:stationId" element={<StationScreen />} />
      </Route>
      <Route element={<RequireRole roles={['ENGINEER', 'ADMIN']} />}>
        <Route path="/dashboard" element={<DashboardPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  )
}
