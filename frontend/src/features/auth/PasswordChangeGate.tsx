import { Navigate, Outlet, useLocation } from 'react-router'
import { useAppSelector } from '../../app/hooks'

// A user with a temporary password (new staff, the seeded admin) must change it before
// anything else (§6.1): every page sends them to /change-password. The server agrees: their
// token carries no roles, so only /auth/change-password would work anyway.
export function PasswordChangeGate() {
  const user = useAppSelector((state) => state.auth.user)
  const { pathname } = useLocation()

  if (user?.mustChangePassword && pathname !== '/change-password') {
    return <Navigate to="/change-password" replace />
  }
  return <Outlet />
}
