import Box from '@mui/material/Box'
import CircularProgress from '@mui/material/CircularProgress'
import { Navigate, Outlet, useLocation } from 'react-router'
import { useAppSelector } from '../../app/hooks'
import type { User } from './authSlice'
import { ForbiddenPage } from '../../pages/ForbiddenPage'

interface Props {
  /** Who may open these pages. Left out: anyone who is logged in. */
  roles?: User['role'][]
}

// A gate in front of a group of routes (DESIGN §6.3). This is for the user's comfort only:
// the real check is on the server, which refuses the API calls anyway (403). Hiding a page
// in the browser protects nothing by itself.
export function RequireAuth({ roles }: Props) {
  const { user, sessionChecked } = useAppSelector((state) => state.auth)
  const location = useLocation()

  if (!sessionChecked) {
    // A reload on a protected page: wait for the startup refresh instead of sending a
    // logged-in user to the login page for nothing.
    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', mt: 6 }}>
        <CircularProgress aria-label="Checking your session" />
      </Box>
    )
  }
  if (!user) {
    // Remember where they wanted to go: the login page sends them back there (7.6).
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  }
  if (roles && !roles.includes(user.role)) {
    // The address stays the same; the page says why there is nothing here.
    return <ForbiddenPage />
  }
  return <Outlet />
}
